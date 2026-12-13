package com.kitlisto;

import com.kitlisto.audit.AuditLog;
import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La auditoria de una escritura de catalogo vive en la MISMA transaccion que el cambio. Se inyecta un fallo
 * DESPUES de que la fila de auditoria real ya se inserto (se decora el AuditLog real): si la transaccion fuera
 * distinta, la fila de auditoria quedaria huerfana; si es la misma, ambas se revierten. Ademas, el 500 resultante
 * no puede filtrar el mensaje interno, SQL ni la clase de la excepcion.
 */
@Import(AuditAtomicityIT.FailAfterAudit.class)
class AuditAtomicityIT extends AbstractApiIT {

    private static final String BASE = "/api/v1/bookstore/catalog/products";
    private static final String INTERNAL_MESSAGE =
            "INSERT INTO secret_table (password) VALUES ('hunter2') violates constraint secret_uk on kitlisto_app";
    static final AtomicReference<String> FAIL_AFTER_ACTION = new AtomicReference<>();

    @TestConfiguration(proxyBeanMethods = false)
    static class FailAfterAudit {
        @Bean
        @Primary
        AuditLog failAfterRecordingAuditLog(@Qualifier("jdbcAuditLog") AuditLog real) {
            return new AuditLog() {
                @Override
                public void record(com.kitlisto.audit.AuditEvent event) {
                    real.record(event);
                    if (event.action().equals(FAIL_AFTER_ACTION.get())) {
                        throw new IllegalStateException(INTERNAL_MESSAGE);
                    }
                }

                @Override
                public void recordIndependent(com.kitlisto.audit.AuditEvent event) {
                    real.recordIndependent(event);
                }
            };
        }
    }

    @AfterEach
    void disarm() {
        FAIL_AFTER_ACTION.set(null);
    }

    private static String product(String sku) {
        return "{\"sku\":\"" + sku + "\",\"name\":\"Atomico\",\"price\":10}";
    }

    private static void assertOpaqueServerError(ApiClient.Response response) {
        assertThat(response.status()).isEqualTo(500);
        assertThat(response.header("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
        assertThat(response.json().get("title").asString()).isEqualTo("Error interno");
        assertThat(response.body()).doesNotContain("hunter2").doesNotContain("secret_table").doesNotContain("INSERT")
                .doesNotContain("kitlisto_app").doesNotContain("IllegalState").doesNotContain("Exception")
                .doesNotContain("com.kitlisto").doesNotContain("trace").doesNotContain("\"message\"");
    }

    private int auditRows(UUID tenantId, String action) {
        return admin.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id = ? AND action = ?", Integer.class,
                tenantId, action);
    }

    @Test
    void failureAfterTheAuditInsertRollsBackTheCreateAndItsAuditRow() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        String sku = "ATO-" + UUID.randomUUID().toString().substring(0, 8);
        FAIL_AFTER_ACTION.set("PRODUCT_CREATED");

        ApiClient.Response failed = owner.postJson(BASE, product(sku));

        assertOpaqueServerError(failed);
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE tenant_id = ?", Integer.class, store.tenantId()))
                .as("el producto no quedo").isZero();
        assertThat(auditRows(store.tenantId(), "PRODUCT_CREATED")).as("ni su fila de auditoria").isZero();
        assertThat(owner.get("/api/v1/auth/me").status()).as("la sesion sigue viva tras un 500").isEqualTo(200);

        FAIL_AFTER_ACTION.set(null);
        assertThat(owner.postJson(BASE, product(sku)).status()).as("reintento tras el fallo").isEqualTo(201);
        assertThat(auditRows(store.tenantId(), "PRODUCT_CREATED")).isEqualTo(1);
    }

    @Test
    void failureAfterTheAuditInsertRollsBackTheUpdateAndItsAuditRow() {
        TestData.Bookstore store = data.createBookstore();
        UUID id = data.createProduct(store.tenantId(), "ATO-" + UUID.randomUUID().toString().substring(0, 8), "Original");
        String before = admin.queryForObject("SELECT to_jsonb(p)::text FROM product p WHERE id = ?", String.class, id);
        ApiClient owner = loggedIn(store.owner().email());
        FAIL_AFTER_ACTION.set("PRODUCT_UPDATED");

        ApiClient.Response failed = owner.patchJson(BASE + "/" + id, "{\"name\":\"Cambiado\",\"price\":99}");

        assertOpaqueServerError(failed);
        assertThat(admin.queryForObject("SELECT to_jsonb(p)::text FROM product p WHERE id = ?", String.class, id))
                .isEqualTo(before);
        assertThat(auditRows(store.tenantId(), "PRODUCT_UPDATED")).isZero();
    }

    @Test
    void failureAfterTheAuditInsertRollsBackTheArchiveAndItsAuditRow() {
        TestData.Bookstore store = data.createBookstore();
        UUID id = data.createProduct(store.tenantId(), "ATO-" + UUID.randomUUID().toString().substring(0, 8), "Original");
        ApiClient owner = loggedIn(store.owner().email());
        FAIL_AFTER_ACTION.set("PRODUCT_ARCHIVED");

        ApiClient.Response failed = owner.delete(BASE + "/" + id);

        assertOpaqueServerError(failed);
        assertThat(admin.queryForObject("SELECT status FROM product WHERE id = ?", String.class, id)).isEqualTo("ACTIVE");
        assertThat(auditRows(store.tenantId(), "PRODUCT_ARCHIVED")).isZero();
    }

    @Test
    void anAuditFailureDuringLoginNeverBlocksOrChangesTheLoginResponse() {
        TestData.Bookstore store = data.createBookstore();
        FAIL_AFTER_ACTION.set("AUTH_LOGIN_SUCCEEDED");

        ApiClient.Response login = client().login(store.owner().email(), TestData.PASSWORD);

        assertThat(login.status()).as("la auditoria de login es de mejor esfuerzo").isEqualTo(200);
        assertThat(login.body()).doesNotContain("hunter2").doesNotContain("secret_table");
    }

    @Test
    void successfulWritesProduceExactlyOneAuditRowEachInTheirOwnTenant() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        ApiClient ownerA = loggedIn(a.owner().email());

        assertThat(ownerA.postJson(BASE, product("ATO-" + UUID.randomUUID().toString().substring(0, 8))).status()).isEqualTo(201);

        assertThat(auditRows(a.tenantId(), "PRODUCT_CREATED")).isEqualTo(1);
        assertThat(auditRows(b.tenantId(), "PRODUCT_CREATED")).isZero();
    }
}
