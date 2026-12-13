package com.kitlisto;

import com.kitlisto.catalog.product.ProductService;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantRole;
import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.PostgresTestSupport;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** RLS con el rol de la aplicacion (kitlisto_app) y el puente @TenantTransactional. */
class RlsBridgeIT extends AbstractApiIT {

    @Autowired
    private ProductService productService;

    @AfterEach
    void clearContext() {
        TenantContextHolder.clear();
    }

    private static long count(Connection c, String sql) throws Exception {
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    @Test
    void appRoleWithoutSessionContextSeesAndWritesNothing() throws Exception {
        TestData.Bookstore store = data.createBookstore();
        data.createProduct(store.tenantId(), "RLS-" + UUID.randomUUID(), "Existe");

        try (Connection c = PostgresTestSupport.appJdbc().getDataSource().getConnection()) {
            assertThat(count(c, "SELECT count(*) FROM product")).isZero();
            assertThat(count(c, "SELECT count(*) FROM tenant")).isZero();
            assertThat(count(c, "SELECT count(*) FROM tenant_membership")).isZero();
            assertThat(count(c, "SELECT count(*) FROM audit_log")).isZero();
            assertThatThrownBy(() -> {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO product (tenant_id, sku, name, price, data_origin) "
                        + "VALUES (?::uuid, 'X', 'X', 1, 'synthetic')")) {
                    ps.setString(1, store.tenantId().toString());
                    ps.executeUpdate();
                }
            }).hasMessageContaining("row-level security");
        }
        assertThat(count(PostgresTestSupport.appJdbc().getDataSource().getConnection(), "SELECT count(*) FROM app_user"))
                .as("app_user no tiene RLS: el login necesita buscar por email").isPositive();
    }

    @Test
    void setConfigIsLocalToTheTransactionAndIsolatesTenants() throws Exception {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        data.createProduct(a.tenantId(), "A-" + UUID.randomUUID(), "De A");
        data.createProduct(b.tenantId(), "B-" + UUID.randomUUID(), "De B");

        try (Connection c = PostgresTestSupport.appJdbc().getDataSource().getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
                ps.setString(1, a.tenantId().toString());
                ps.execute();
            }
            assertThat(count(c, "SELECT count(*) FROM product")).isEqualTo(1);
            try (PreparedStatement ps = c.prepareStatement("SELECT name FROM product")) {
                ResultSet rs = ps.executeQuery();
                rs.next();
                assertThat(rs.getString(1)).isEqualTo("De A");
            }
            assertThatThrownBy(() -> {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO product (tenant_id, sku, name, price, data_origin) "
                        + "VALUES (?::uuid, 'CRUCE', 'X', 1, 'synthetic')")) {
                    ps.setString(1, b.tenantId().toString());
                    ps.executeUpdate();
                }
            }).hasMessageContaining("row-level security");
            c.rollback();
            // Tras terminar la transaccion el contexto desaparece (fail-closed otra vez).
            assertThat(count(c, "SELECT count(*) FROM product")).isZero();
        }
    }

    @Test
    void tenantUseCaseWithoutTenantContextFailsBeforeReachingTheDatabase() {
        TenantContextHolder.clear();

        assertThatThrownBy(() -> productService.list("ACTIVE", 0, 20)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> productService.get(UUID.randomUUID())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void tenantUseCaseBindsTheContextOfItsOwnTenantOnly() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        data.createProduct(a.tenantId(), "SA-" + UUID.randomUUID(), "De A");
        UUID productOfB = data.createProduct(b.tenantId(), "SB-" + UUID.randomUUID(), "De B");

        TenantContextHolder.set(new TenantContext(a.owner().id(), a.tenantId(), UUID.randomUUID(), TenantRole.BOOKSTORE_OWNER));
        com.kitlisto.shared.PageResult<com.kitlisto.catalog.product.Product> page = productService.list("ACTIVE", 0, 20);

        assertThat(page.items()).extracting(p -> p.name()).containsExactly("De A");
        assertThatThrownBy(() -> productService.get(productOfB)).isInstanceOf(com.kitlisto.shared.ResourceNotFoundException.class);
    }

    @Test
    void auditLogIsAppendOnlyForTheAppRole() throws Exception {
        TestData.Bookstore store = data.createBookstore();
        try (Connection c = PostgresTestSupport.appJdbc().getDataSource().getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement ps = c.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
                ps.setString(1, store.tenantId().toString());
                ps.execute();
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO audit_log (id, tenant_id, actor_type, action, outcome, data_origin) "
                    + "VALUES (gen_random_uuid(), ?::uuid, 'SYSTEM', 'TEST_EVENT', 'SUCCESS', 'synthetic')")) {
                ps.setString(1, store.tenantId().toString());
                assertThat(ps.executeUpdate()).isEqualTo(1);
            }
            assertThat(count(c, "SELECT count(*) FROM audit_log")).isEqualTo(1);
            assertThatThrownBy(() -> {
                try (PreparedStatement ps = c.prepareStatement("UPDATE audit_log SET action = 'MODIFICADO'")) {
                    ps.executeUpdate();
                }
            }).isInstanceOf(java.sql.SQLException.class);
            c.rollback();
        }
        assertThatThrownBy(() -> PostgresTestSupport.appJdbc().update("DELETE FROM product"))
                .isInstanceOf(DataAccessException.class);
    }
}
