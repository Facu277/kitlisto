package com.kitlisto;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.catalog.product.ProductService;
import com.kitlisto.tenancy.RlsSession;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantRole;
import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Contrato de errores (codes), dinero como texto, filtros de tenant, Fetch Metadata, auditoria (actor_type, L3) y RLS al unirse a transacciones. */
class ContractAndHardeningIT extends AbstractApiIT {

    private static final String BASE = "/api/v1/bookstore/catalog/products";

    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private RlsSession rls;
    @Autowired
    private AuditLog auditLog;
    @Autowired
    private ProductService productService;
    @Autowired
    private JdbcTemplate appJdbc;

    @AfterEach
    void clearContext() {
        TenantContextHolder.clear();
    }

    private static String sku() {
        return "CTR-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String product(String sku, String price) {
        return "{\"sku\":\"" + sku + "\",\"name\":\"Producto\",\"price\":" + price + "}";
    }

    private static String code(ApiClient.Response response) {
        return response.json().get("code").asString();
    }

    @Test
    void everyErrorCarriesAStableCodeAndNeverRepeatsTheRequestedPath() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        ApiClient staff = loggedIn(store.staff().email());
        ApiClient anonymous = client();
        String sku = sku();
        String id = owner.postJson(BASE, product(sku, "10")).json().get("id").asString();

        assertThat(code(anonymous.get(BASE))).isEqualTo("UNAUTHENTICATED");
        assertThat(code(staff.postJson(BASE, product(sku(), "1")))).isEqualTo("FORBIDDEN");
        assertThat(code(anonymous.postJsonWithoutCsrf(BASE, "{}"))).isEqualTo("CSRF_INVALID");
        assertThat(code(owner.get(BASE + "/" + UUID.randomUUID()))).isEqualTo("NOT_FOUND");
        assertThat(code(owner.postJson(BASE, product(sku, "10")))).isEqualTo("SKU_DUPLICATE");
        assertThat(code(owner.postJson(BASE, product(sku(), "-1")))).isEqualTo("VALIDATION_FAILED");
        assertThat(code(owner.get(BASE + "?size=0"))).isEqualTo("VALIDATION_FAILED");
        assertThat(code(owner.get(BASE + "/no-es-uuid"))).isEqualTo("VALIDATION_FAILED");
        assertThat(code(owner.postJson(BASE, "{no es json"))).isEqualTo("BAD_REQUEST");
        assertThat(code(owner.postRaw(BASE, "text/plain", "x"))).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
        assertThat(code(owner.get(BASE, "X-Tenant-Id", UUID.randomUUID().toString()))).isEqualTo("TENANT_NOT_ALLOWED");
        assertThat(code(owner.send("PUT", BASE, "{}", true))).isEqualTo("METHOD_NOT_ALLOWED");
        owner.delete(BASE + "/" + id);
        assertThat(code(owner.patchJson(BASE + "/" + id, "{\"name\":\"X\"}"))).isEqualTo("PRODUCT_ARCHIVED");

        ApiClient.Response unknown = owner.get("/api/v1/ruta-con-texto-reflejado-ZZZ");
        assertThat(unknown.status()).isEqualTo(404);
        assertThat(code(unknown)).isEqualTo("NOT_FOUND");
        assertThat(unknown.body()).as("no se repite la ruta pedida").doesNotContain("ZZZ").doesNotContain("/api/v1/ruta");
        assertThat(unknown.json().get("instance").asString()).startsWith("urn:uuid:");
        assertThat(unknown.json().get("instance").asString()).isEqualTo("urn:uuid:" + unknown.json().get("requestId").asString());
    }

    @Test
    void loginErrorsUseStableCodes() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = client();
        api.fetchCsrf();
        assertThat(code(api.postJson("/api/v1/auth/login", loginBody(store.owner().email(), "incorrecta-1"))))
                .isEqualTo("AUTH_INVALID_CREDENTIALS");
        for (int i = 0; i < 4; i++) {
            api.postJson("/api/v1/auth/login", loginBody(store.owner().email(), "incorrecta-1"));
        }
        ApiClient.Response blocked = api.postJson("/api/v1/auth/login", loginBody(store.owner().email(), TestData.PASSWORD));
        assertThat(blocked.status()).isEqualTo(429);
        assertThat(code(blocked)).isEqualTo("AUTH_RATE_LIMITED");
    }

    @Test
    void moneyIsReturnedAsDecimalStringAndAcceptedAsStringOrNumberWithAtMostTwoDecimals() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());

        ApiClient.Response fromNumber = owner.postJson(BASE, product(sku(), "1234.5"));
        ApiClient.Response fromString = owner.postJson(BASE, product(sku(), "\"99.90\""));
        ApiClient.Response integer = owner.postJson(BASE, product(sku(), "\"7\""));

        assertThat(fromNumber.json().get("price").asString()).isEqualTo("1234.50");
        assertThat(fromString.json().get("price").asString()).isEqualTo("99.90");
        assertThat(integer.json().get("price").asString()).isEqualTo("7.00");
        assertThat(owner.get(BASE).json().get("items").get(0).get("price").isString()).isTrue();
        assertThat(owner.postJson(BASE, product(sku(), "\"1.234\"")).status()).isEqualTo(400);
        assertThat(owner.postJson(BASE, product(sku(), "\"-1.00\"")).status()).isEqualTo(400);
        assertThat(owner.postJson(BASE, product(sku(), "\"1e2\"")).status()).as("notacion cientifica con escala valida").isLessThan(500);
        assertThat(owner.postJson(BASE, product(sku(), "\"abc\"")).status()).isEqualTo(400);
    }

    @Test
    void controlCharactersAreRejectedButLineBreaksAreAllowedInDescriptions() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());

        assertThat(owner.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"a\\u0001b\",\"price\":1}").status()).isEqualTo(400);
        assertThat(owner.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"a\\nb\",\"price\":1}").status()).as("salto de linea en nombre").isEqualTo(400);
        assertThat(owner.postJson(BASE, "{\"sku\":\"a\\u0000b\",\"name\":\"X\",\"price\":1}").status()).isEqualTo(400);
        assertThat(owner.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"X\",\"description\":\"a\\u0007b\",\"price\":1}").status()).isEqualTo(400);
        ApiClient.Response multiline = owner.postJson(BASE,
                "{\"sku\":\"" + sku() + "\",\"name\":\"X\",\"description\":\"linea1\\r\\n\\tlinea2\",\"price\":1}");
        assertThat(multiline.status()).isEqualTo(201);

        ApiClient anonymous = client();
        anonymous.fetchCsrf();
        ApiClient.Response nulEmail = anonymous.postJson("/api/v1/auth/login", "{\"email\":\"a\\u0000@example.test\",\"password\":\"x\"}");
        assertThat(nulEmail.status()).as("NUL en email: 400, no 500").isEqualTo(400);
    }

    @Test
    void tenantNameVariantsInHeadersAndParametersAreRejectedOnEveryPath() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        String other = UUID.randomUUID().toString();

        for (String header : List.of("X-Tenant-Id", "x-bookstore-id", "X-Owner-Id", "X_Tenant_Id", "Tenant-Id", "X-Tenant.Id")) {
            assertThat(owner.get(BASE, header, other).status()).as(header).isEqualTo(400);
            assertThat(client().get("/actuator/health", header, other).status()).as(header + " en ruta publica").isEqualTo(400);
        }
        for (String param : List.of("tenantId", "tenant_id", "tenant-id", "tenant.id", "TENANTID", "ownerId", "owner_id",
                "bookstoreId", "bookstore-id")) {
            assertThat(owner.get(BASE + "?" + param + "=" + other).status()).as(param).isEqualTo(400);
            assertThat(client().get("/actuator/health?" + param + "=" + other).status()).as(param + " en ruta publica").isEqualTo(400);
        }
        // parametros de formulario (cuerpo x-www-form-urlencoded) tambien cuentan
        ApiClient anonymous = client();
        anonymous.fetchCsrf();
        assertThat(anonymous.postRaw("/api/v1/auth/login", "application/x-www-form-urlencoded", "tenantId=" + other).status())
                .isEqualTo(400);
        assertThat(owner.get(BASE).status()).isEqualTo(200);
    }

    @Test
    void crossSiteStateChangingRequestsAreRejectedBeforeTheCsrfToken() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());

        ApiClient.Response crossSite = owner.postJson(BASE, product(sku(), "1"), "Sec-Fetch-Site", "cross-site");
        assertThat(crossSite.status()).isEqualTo(403);
        assertThat(code(crossSite)).isEqualTo("CSRF_INVALID");
        assertThat(owner.delete(BASE + "/" + UUID.randomUUID(), "Sec-Fetch-Site", "cross-site").status()).isEqualTo(403);
        assertThat(owner.postJson(BASE, product(sku(), "1"), "Sec-Fetch-Site", "same-origin").status()).isEqualTo(201);
        assertThat(owner.postJson(BASE, product(sku(), "1"), "Sec-Fetch-Site", "same-site").status()).isEqualTo(201);
        assertThat(owner.get(BASE, "Sec-Fetch-Site", "cross-site").status()).as("lecturas no se bloquean").isEqualTo(200);
    }

    @Test
    void auditRowsCarryTheActorType() {
        TestData.Bookstore store = data.createBookstore();
        String ghost = "actor-" + UUID.randomUUID() + "@example.test";
        ApiClient anonymous = client();
        anonymous.fetchCsrf();
        anonymous.postJson("/api/v1/auth/login", loginBody(ghost, "x"));
        anonymous.postJson("/api/v1/auth/login", loginBody(store.owner().email(), "incorrecta-9"));
        ApiClient owner = loggedIn(store.owner().email());
        owner.postJson(BASE, product(sku(), "1"));
        owner.postJson("/api/v1/auth/logout", null);

        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'AUTH_LOGIN_FAILED' AND actor_type = 'GUEST' "
                + "AND actor_user_id IS NULL AND metadata->>'email_hmac' IS NOT NULL", Integer.class)).isGreaterThanOrEqualTo(1);
        assertThat(admin.queryForObject("SELECT actor_type FROM audit_log WHERE action = 'AUTH_LOGIN_FAILED' AND actor_user_id = ?",
                String.class, store.owner().id())).as("usuario conocido pero no autenticado").isEqualTo("GUEST");
        assertThat(admin.queryForList("SELECT DISTINCT actor_type FROM audit_log WHERE tenant_id = ?", String.class, store.tenantId()))
                .containsExactly("USER");
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action IN ('AUTH_LOGIN_SUCCEEDED','AUTH_LOGOUT','PRODUCT_CREATED') "
                + "AND tenant_id = ?", Integer.class, store.tenantId())).isEqualTo(3);
    }

    @Test
    void aBlockedAccountProducesOneBlockedAuditRowNoMatterHowManyRejections() {
        String ghost = "flood-" + UUID.randomUUID() + "@example.test";
        ApiClient api = client();
        api.fetchCsrf();
        for (int i = 0; i < 40; i++) {
            api.postJson("/api/v1/auth/login", loginBody(ghost, "x-" + i));
        }
        String hmac = admin.queryForObject("SELECT metadata->>'email_hmac' FROM audit_log WHERE action = 'AUTH_LOGIN_FAILED' "
                + "AND metadata->>'email_hmac' IS NOT NULL ORDER BY created_at DESC LIMIT 1", String.class);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'AUTH_LOGIN_BLOCKED' AND metadata->>'email_hmac' = ?",
                Integer.class, hmac)).isEqualTo(1);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'AUTH_LOGIN_FAILED' AND metadata->>'email_hmac' = ?",
                Integer.class, hmac)).isEqualTo(5);
    }

    @Test
    void joiningATransactionBoundToAnotherTenantOrUserFailsAndTheSameTenantJoins() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        data.createProduct(a.tenantId(), sku(), "De A");
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        TenantContextHolder.set(new TenantContext(a.owner().id(), a.tenantId(), UUID.randomUUID(), TenantRole.BOOKSTORE_OWNER));
        Long joined = tx.execute(status -> {
            rls.bindTenant(a.tenantId(), a.owner().id());
            return productService.list("ACTIVE", 0, 10).totalElements();
        });
        assertThat(joined).as("mismo tenant y usuario: se une").isEqualTo(1L);

        TenantContextHolder.set(new TenantContext(b.owner().id(), b.tenantId(), UUID.randomUUID(), TenantRole.BOOKSTORE_OWNER));
        assertThatThrownBy(() -> tx.execute(status -> {
            rls.bindTenant(a.tenantId(), a.owner().id());
            return productService.list("ACTIVE", 0, 10);
        })).isInstanceOf(IllegalStateException.class);

        TenantContextHolder.set(new TenantContext(a.staff().id(), a.tenantId(), UUID.randomUUID(), TenantRole.BOOKSTORE_STAFF));
        assertThatThrownBy(() -> tx.execute(status -> {
            rls.bindTenant(a.tenantId(), a.owner().id());
            return productService.list("ACTIVE", 0, 10);
        })).as("mismo tenant, otro usuario").isInstanceOf(IllegalStateException.class);

        TenantContextHolder.set(new TenantContext(b.owner().id(), b.tenantId(), UUID.randomUUID(), TenantRole.BOOKSTORE_OWNER));
        Long fresh = tx.execute(status -> productService.list("ACTIVE", 0, 10).totalElements());
        assertThat(fresh).as("transaccion sin contexto previo: se fija").isZero();
    }

    @Test
    void auditNeverRebindsTheCallersTransactionAndRejectsForeignOrPlatformEvents() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Map<String, Object> noMetadata = Map.of();

        tx.executeWithoutResult(status -> {
            rls.bindTenant(a.tenantId(), a.owner().id());
            auditLog.record(AuditEvent.of("L3_SAME_TENANT", AuditOutcome.SUCCESS, ActorType.USER, a.tenantId(), a.staff().id(),
                    "product", null, noMetadata));
            assertThat(appJdbc.queryForObject("SELECT current_setting('app.user_id', true)", String.class))
                    .as("el contexto del llamador no cambia").isEqualTo(a.owner().id().toString());
            assertThat(appJdbc.queryForObject("SELECT current_setting('app.tenant_id', true)", String.class))
                    .isEqualTo(a.tenantId().toString());
        });
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'L3_SAME_TENANT' AND tenant_id = ?",
                Integer.class, a.tenantId())).isEqualTo(1);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            rls.bindTenant(a.tenantId(), a.owner().id());
            auditLog.record(AuditEvent.of("L3_FOREIGN", AuditOutcome.SUCCESS, ActorType.USER, b.tenantId(), a.owner().id(),
                    "product", null, noMetadata));
        })).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            rls.bindTenant(a.tenantId(), a.owner().id());
            auditLog.record(AuditEvent.of("L3_PLATFORM", AuditOutcome.FAILURE, ActorType.GUEST, null, null, null, null, noMetadata));
        })).as("evento de plataforma dentro de una transaccion de tenant").isInstanceOf(IllegalStateException.class);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action IN ('L3_FOREIGN','L3_PLATFORM')", Integer.class))
                .isZero();
    }

    @Test
    void recordIndependentSurvivesTheRollbackOfTheCallingTransaction() {
        TestData.Bookstore a = data.createBookstore();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        String action = "R4A_DENIED_" + UUID.randomUUID().toString().substring(0, 8);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            rls.bindTenant(a.tenantId(), a.owner().id());
            auditLog.recordIndependent(AuditEvent.of(action, AuditOutcome.DENIED, ActorType.USER, a.tenantId(), a.owner().id(),
                    "product", null, Map.of("reason", "test")));
            auditLog.record(AuditEvent.of(action + "_ATOMIC", AuditOutcome.SUCCESS, ActorType.USER, a.tenantId(), a.owner().id(),
                    "product", null, Map.of()));
            throw new IllegalArgumentException("rollback");
        })).isInstanceOf(IllegalArgumentException.class);

        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = ?", Integer.class, action)).isEqualTo(1);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = ?", Integer.class, action + "_ATOMIC")).isZero();
    }

    @Test
    void platformEventsAreWrittenWithoutTenantContextAndOnlyOutsideTenantTransactions() {
        String action = "PLATFORM_" + UUID.randomUUID().toString().substring(0, 8);
        auditLog.record(AuditEvent.of(action, AuditOutcome.FAILURE, ActorType.GUEST, null, null, null, null, Map.of()));
        auditLog.recordIndependent(AuditEvent.of(action, AuditOutcome.DENIED, ActorType.SYSTEM, null, null, null, null, Map.of()));

        assertThat(admin.queryForList("SELECT actor_type FROM audit_log WHERE action = ? AND tenant_id IS NULL ORDER BY actor_type",
                String.class, action)).containsExactly("GUEST", "SYSTEM");
    }
}
