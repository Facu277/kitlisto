package com.kitlisto;

import com.kitlisto.tenancy.RlsSession;
import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * set_config(..., true) es local a la transaccion: ninguna conexion del pool de la APLICACION debe conservar
 * app.tenant_id / app.user_id al devolverse, ni tras exito, error o rollback, ni bajo concurrencia entre tenants.
 */
class RlsConnectionLeakIT extends AbstractApiIT {

    private static final String BASE = "/api/v1/bookstore/catalog/products";

    @Autowired
    private DataSource appDataSource;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private RlsSession rlsSession;

    /** Toma TODAS las conexiones del pool (hasta su maximo) y verifica que ninguna tenga contexto. Devuelve los pids vistos. */
    private Set<Integer> assertEveryPooledConnectionIsClean() throws Exception {
        int max = appDataSource instanceof HikariDataSource hikari ? hikari.getMaximumPoolSize() : 10;
        List<Connection> held = new ArrayList<>();
        Set<Integer> pids = new HashSet<>();
        try {
            for (int i = 0; i < max; i++) {
                Connection c = appDataSource.getConnection();
                held.add(c);
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT pg_backend_pid(), current_setting('app.tenant_id', true), current_setting('app.user_id', true), "
                                + "(SELECT count(*) FROM product)");
                     ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    pids.add(rs.getInt(1));
                    assertThat(rs.getString(2)).as("app.tenant_id en pid %d", rs.getInt(1)).isIn((String) null, "");
                    assertThat(rs.getString(3)).as("app.user_id en pid %d", rs.getInt(1)).isIn((String) null, "");
                    assertThat(rs.getLong(4)).as("filas de product visibles sin contexto (pid %d)", rs.getInt(1)).isZero();
                }
            }
        } finally {
            for (Connection c : held) {
                c.close();
            }
        }
        return pids;
    }

    private int backendPidInsideTenantTransaction(TestData.Bookstore store, boolean fail) {
        JdbcTemplate jdbc = new JdbcTemplate(appDataSource);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int[] pid = new int[1];
        Runnable body = () -> tx.executeWithoutResult(status -> {
            rlsSession.bindTenant(store.tenantId(), store.owner().id());
            pid[0] = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
            assertThat(jdbc.queryForObject("SELECT current_setting('app.tenant_id', true)", String.class))
                    .as("dentro de la transaccion el contexto esta fijado").isEqualTo(store.tenantId().toString());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM product", Integer.class)).isEqualTo(1);
            if (fail) {
                throw new IllegalStateException("fallo simulado dentro de la transaccion de tenant");
            }
        });
        if (fail) {
            assertThatThrownBy(body::run).isInstanceOf(IllegalStateException.class);
        } else {
            body.run();
        }
        return pid[0];
    }

    /** Control negativo: demuestra que el detector SI ve una fuga (set_config de sesion = false, lo que la app nunca hace). */
    @Test
    void controlTheLeakDetectorFlagsAConnectionReturnedToThePoolWithTenantContext() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        data.createProduct(a.tenantId(), "LEAK-" + UUID.randomUUID(), "De A");
        try (Connection dirty = appDataSource.getConnection(); PreparedStatement ps = dirty.prepareStatement(
                "SELECT set_config('app.tenant_id', ?, false)")) {
            ps.setString(1, a.tenantId().toString());
            ps.execute();
        } // vuelve al pool con el contexto pegado
        try {
            assertThatThrownBy(this::assertEveryPooledConnectionIsClean).isInstanceOf(AssertionError.class);
        } finally {
            List<Connection> held = new ArrayList<>(); // toma todo el pool a la vez para limpiar cada conexion fisica
            try {
                int max = appDataSource instanceof HikariDataSource hikari ? hikari.getMaximumPoolSize() : 10;
                for (int i = 0; i < max; i++) {
                    Connection c = appDataSource.getConnection();
                    held.add(c);
                    try (PreparedStatement ps = c.prepareStatement(
                            "SELECT set_config('app.tenant_id', '', false), set_config('app.user_id', '', false)")) {
                        ps.execute();
                    }
                }
            } finally {
                for (Connection c : held) {
                    c.close();
                }
            }
        }
        assertEveryPooledConnectionIsClean();
    }

    @Test
    void theSamePhysicalConnectionCarriesNoTenantAfterCommitOrRollback() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        data.createProduct(a.tenantId(), "LEAK-" + UUID.randomUUID(), "De A");

        int pidCommit = backendPidInsideTenantTransaction(a, false);
        int pidRollback = backendPidInsideTenantTransaction(a, true);

        Set<Integer> seen = assertEveryPooledConnectionIsClean();
        assertThat(seen).as("la conexion que atendio la transaccion de tenant fue reutilizada y revisada")
                .contains(pidCommit, pidRollback);
    }

    @Test
    void aTenantTransactionNeverInheritsTheContextOfThePreviousTenantOnTheSameConnection() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        data.createProduct(a.tenantId(), "LEAK-A-" + UUID.randomUUID(), "De A");
        data.createProduct(b.tenantId(), "LEAK-B-" + UUID.randomUUID(), "De B");

        Set<Integer> pids = new HashSet<>();
        for (int i = 0; i < 6; i++) {
            pids.add(backendPidInsideTenantTransaction(i % 2 == 0 ? a : b, false)); // cada llamada exige ver 1 producto propio
        }
        assertThat(pids.size()).as("conexiones usadas (con una sola, el cruce A->B->A queda demostrado)").isPositive();

        // Una transaccion sin bindTenant, sobre una conexion ya usada por tenants, no ve nada.
        JdbcTemplate jdbc = new JdbcTemplate(appDataSource);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM product", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM tenant", Integer.class)).isZero();
        });
    }

    @Test
    void poolIsCleanAfterHttpTrafficIncludingFailedAndRejectedRequests() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        ApiClient ownerA = loggedIn(a.owner().email());
        ApiClient ownerB = loggedIn(b.owner().email());
        ApiClient staffA = loggedIn(a.staff().email());
        String sku = "LEAK-" + UUID.randomUUID().toString().substring(0, 8);

        ownerA.postJson(BASE, "{\"sku\":\"" + sku + "\",\"name\":\"Uno\",\"price\":10}");
        ownerA.postJson(BASE, "{\"sku\":\"" + sku + "\",\"name\":\"Duplicado\",\"price\":10}"); // 409: rollback
        ownerB.postJson(BASE, "{\"sku\":\"" + sku + "\",\"name\":\"De B\",\"price\":10}");
        ownerA.get(BASE);
        ownerB.get(BASE + "/" + UUID.randomUUID());                                              // 404
        staffA.postJson(BASE, "{\"sku\":\"OTRO\",\"name\":\"X\",\"price\":1}");                   // 403
        ownerA.postJson(BASE, "{\"sku\":\"MAL\",\"name\":\"\",\"price\":-1}");                    // 400
        ownerB.get(BASE, "X-Tenant-Id", a.tenantId().toString());                                 // 400

        Set<Integer> seen = assertEveryPooledConnectionIsClean();
        assertThat(seen).isNotEmpty();
    }

    @Test
    void concurrentRequestsOfTwoTenantsNeverSeeEachOthersRows() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        Set<String> skusOfA = new HashSet<>();
        Set<String> skusOfB = new HashSet<>();
        for (int i = 0; i < 5; i++) {
            String skuA = "CA-" + i + "-" + UUID.randomUUID().toString().substring(0, 6);
            String skuB = "CB-" + i + "-" + UUID.randomUUID().toString().substring(0, 6);
            data.createProduct(a.tenantId(), skuA, "A" + i);
            data.createProduct(b.tenantId(), skuB, "B" + i);
            skusOfA.add(skuA);
            skusOfB.add(skuB);
        }
        int threads = 8;
        int iterations = 15;
        List<ApiClient> clients = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            clients.add(loggedIn(i % 2 == 0 ? a.owner().email() : b.owner().email()));
        }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<List<String>>> results = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            ApiClient client = clients.get(t);
            Set<String> mine = t % 2 == 0 ? skusOfA : skusOfB;
            Set<String> theirs = t % 2 == 0 ? skusOfB : skusOfA;
            Callable<List<String>> job = () -> {
                List<String> violations = new ArrayList<>();
                start.await();
                for (int i = 0; i < iterations; i++) {
                    ApiClient.Response list = client.get(BASE + "?size=100");
                    if (list.status() != 200) {
                        violations.add("status " + list.status());
                        continue;
                    }
                    Set<String> seen = new HashSet<>();
                    list.json().get("items").forEach(item -> seen.add(item.get("sku").asString()));
                    if (!seen.equals(mine)) {
                        violations.add("vio " + seen + " esperado " + mine);
                    }
                    seen.retainAll(theirs);
                    if (!seen.isEmpty()) {
                        violations.add("fuga entre tenants: " + seen);
                    }
                }
                return violations;
            };
            results.add(pool.submit(job));
        }
        start.countDown();
        List<String> all = new ArrayList<>();
        for (Future<List<String>> result : results) {
            all.addAll(result.get(120, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        assertThat(all).isEmpty();
        assertEveryPooledConnectionIsClean();
    }
}
