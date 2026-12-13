package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Catalogo: roles, aislamiento entre tenants, validacion, paginacion, archivado y auditoria. */
class CatalogIT extends AbstractApiIT {

    private static final String BASE = "/api/v1/bookstore/catalog/products";

    private static String product(String sku, String name, String price) {
        return "{\"sku\":\"" + sku + "\",\"name\":\"" + name + "\",\"description\":\"Producto ficticio\",\"price\":" + price + "}";
    }

    private String sku() {
        return "SKU-" + UUID.randomUUID().toString().substring(0, 8);
    }

    @Test
    void ownerCreatesReadsUpdatesAndListsProducts() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        String sku = sku();

        ApiClient.Response created = owner.postJson(BASE, product(sku, "Cuaderno A4", "2500.5"));

        assertThat(created.status()).isEqualTo(201);
        String id = created.json().get("id").asString();
        assertThat(created.header("Location")).hasValueSatisfying(v -> assertThat(v).endsWith(BASE + "/" + id));
        assertThat(created.json().get("price").isString()).as("el precio se serializa como texto").isTrue();
        assertThat(created.json().get("price").asString()).isEqualTo("2500.50");
        assertThat(owner.get(BASE + "/" + id).json().get("price").asString()).isEqualTo("2500.50");
        assertThat(created.json().get("currency").asString()).isEqualTo("ARS");
        assertThat(created.json().get("status").asString()).isEqualTo("ACTIVE");
        assertThat(created.body()).doesNotContain("tenant");

        assertThat(owner.get(BASE + "/" + id).json().get("sku").asString()).isEqualTo(sku);

        ApiClient.Response patched = owner.patchJson(BASE + "/" + id, "{\"price\":3000,\"name\":\"Cuaderno A4 rayado\"}");
        assertThat(patched.status()).isEqualTo(200);
        assertThat(patched.json().get("name").asString()).isEqualTo("Cuaderno A4 rayado");
        assertThat(patched.json().get("price").asString()).isEqualTo("3000.00");

        ApiClient.Response list = owner.get(BASE);
        assertThat(list.status()).isEqualTo(200);
        assertThat(list.json().get("totalElements").asInt()).isEqualTo(1);
        assertThat(list.json().get("items").get(0).get("id").asString()).isEqualTo(id);
    }

    @Test
    void staffCanOnlyRead() {
        TestData.Bookstore store = data.createBookstore();
        UUID existing = data.createProduct(store.tenantId(), sku(), "Existente");
        ApiClient staff = loggedIn(store.staff().email());

        assertThat(staff.get(BASE).status()).isEqualTo(200);
        assertThat(staff.get(BASE + "/" + existing).status()).isEqualTo(200);
        assertThat(staff.postJson(BASE, product(sku(), "Nuevo", "10")).status()).isEqualTo(403);
        assertThat(staff.patchJson(BASE + "/" + existing, "{\"name\":\"Cambio\"}").status()).isEqualTo(403);
        assertThat(staff.delete(BASE + "/" + existing).status()).isEqualTo(403);
        assertThat(admin.queryForObject("SELECT name FROM product WHERE id = ?", String.class, existing)).isEqualTo("Existente");
        assertThat(admin.queryForObject("SELECT status FROM product WHERE id = ?", String.class, existing)).isEqualTo("ACTIVE");
    }

    @Test
    void staffGets403BeforeBodyValidationOrResourceLookup() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient staff = loggedIn(store.staff().email());

        assertThat(staff.postJson(BASE, "{\"price\":-1}").status()).as("cuerpo invalido").isEqualTo(403);
        assertThat(staff.patchJson(BASE + "/" + UUID.randomUUID(), "{}").status()).as("recurso inexistente").isEqualTo(403);
        assertThat(staff.delete(BASE + "/" + UUID.randomUUID()).status()).isEqualTo(403);
    }

    @Test
    void anotherTenantsProductLooksExactlyLikeANonexistentOne() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        UUID productOfA = data.createProduct(a.tenantId(), sku(), "Solo de A");
        ApiClient ownerB = loggedIn(b.owner().email());
        ApiClient staffB = loggedIn(b.staff().email());
        UUID ghost = UUID.randomUUID();

        for (ApiClient api : List.of(ownerB, staffB)) {
            ApiClient.Response foreign = api.get(BASE + "/" + productOfA);
            ApiClient.Response missing = api.get(BASE + "/" + ghost);
            assertThat(foreign.status()).isEqualTo(404);
            assertThat(missing.status()).isEqualTo(404);
            assertThat(foreign.json().get("title")).isEqualTo(missing.json().get("title"));
            assertThat(foreign.json().get("detail")).isEqualTo(missing.json().get("detail"));
            assertThat(foreign.json().get("status")).isEqualTo(missing.json().get("status"));
        }
        assertThat(ownerB.patchJson(BASE + "/" + productOfA, "{\"name\":\"Hackeado\"}").status()).isEqualTo(404);
        assertThat(ownerB.patchJson(BASE + "/" + ghost, "{\"name\":\"Hackeado\"}").status()).isEqualTo(404);
        assertThat(ownerB.delete(BASE + "/" + productOfA).status()).isEqualTo(404);
        assertThat(ownerB.get(BASE).json().get("totalElements").asInt()).isZero();
        assertThat(admin.queryForObject("SELECT name || '/' || status FROM product WHERE id = ?", String.class, productOfA))
                .isEqualTo("Solo de A/ACTIVE");
    }

    @Test
    void tenantInBodyQueryOrHeaderIsRejectedWith400() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        ApiClient ownerA = loggedIn(a.owner().email());
        String foreignTenant = b.tenantId().toString();

        assertThat(ownerA.get(BASE, "X-Tenant-Id", foreignTenant).status()).isEqualTo(400);
        assertThat(ownerA.get(BASE, "x-tenant-id", a.tenantId().toString()).status()).as("incluso el propio").isEqualTo(400);
        assertThat(ownerA.get(BASE + "?tenantId=" + foreignTenant).status()).isEqualTo(400);
        assertThat(ownerA.get(BASE + "?ownerId=" + foreignTenant).status()).isEqualTo(400);
        assertThat(ownerA.get(BASE + "?bookstoreId=" + foreignTenant).status()).isEqualTo(400);
        assertThat(ownerA.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"X\",\"price\":1,\"tenantId\":\""
                + foreignTenant + "\"}").status()).isEqualTo(400);
        assertThat(ownerA.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"X\",\"price\":1,\"ownerId\":\""
                + foreignTenant + "\"}").status()).isEqualTo(400);
        assertThat(ownerA.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"X\",\"price\":1,\"bookstoreId\":\""
                + foreignTenant + "\"}").status()).isEqualTo(400);
        assertThat(ownerA.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"X\",\"price\":1,\"currency\":\"USD\"}").status())
                .as("la moneda no se acepta del cliente").isEqualTo(400);
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE tenant_id IN (?, ?)", Integer.class,
                a.tenantId(), b.tenantId())).isZero();
    }

    @Test
    void skuIsUniquePerTenantNotGlobally() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        ApiClient ownerA = loggedIn(a.owner().email());
        ApiClient ownerB = loggedIn(b.owner().email());
        String sku = sku();

        assertThat(ownerA.postJson(BASE, product(sku, "Uno", "10")).status()).isEqualTo(201);
        ApiClient.Response duplicate = ownerA.postJson(BASE, product(sku, "Dos", "20"));
        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.body()).doesNotContain("Exception").doesNotContain("constraint").doesNotContain("product_tenant_sku_uk");
        assertThat(ownerB.postJson(BASE, product(sku, "Uno de B", "10")).status()).as("otro tenant, mismo SKU").isEqualTo(201);
        assertThat(ownerA.get(BASE).json().get("totalElements").asInt()).isEqualTo(1);
    }

    @Test
    void validationNamesFieldsButNeverEchoesValues() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());

        ApiClient.Response negative = owner.postJson(BASE, product(sku(), "Valido", "-77.5"));
        assertThat(negative.status()).isEqualTo(400);
        assertThat(negative.body()).contains("price").doesNotContain("-77.5");

        ApiClient.Response threeDecimals = owner.postJson(BASE, product(sku(), "Valido", "10.123"));
        assertThat(threeDecimals.status()).isEqualTo(400);
        assertThat(threeDecimals.body()).contains("price").doesNotContain("10.123");

        ApiClient.Response badSku = owner.postJson(BASE, product("sku con espacios <script>", "Valido", "10"));
        assertThat(badSku.status()).isEqualTo(400);
        assertThat(badSku.body()).contains("sku").doesNotContain("<script>");

        assertThat(owner.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"\",\"price\":10}").status()).isEqualTo(400);
        assertThat(owner.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"" + "n".repeat(201) + "\",\"price\":10}").status())
                .isEqualTo(400);
        assertThat(owner.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"X\"}").status()).as("sin precio").isEqualTo(400);
        assertThat(owner.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"X\",\"price\":\"abc\"}").status()).isEqualTo(400);
        assertThat(owner.patchJson(BASE + "/" + UUID.randomUUID(), "{}").status()).as("PATCH vacio").isEqualTo(400);
        assertThat(owner.postRaw(BASE, "text/plain", "x").status()).isEqualTo(415);
        assertThat(owner.get(BASE + "/no-es-un-uuid").status()).isEqualTo(400);
    }

    @Test
    void paginationIsBoundedAndStable() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        for (String name : List.of("Carpeta", "Lapiz", "Regla")) {
            owner.postJson(BASE, product(sku(), name, "10"));
        }

        ApiClient.Response second = owner.get(BASE + "?page=1&size=2");

        assertThat(second.status()).isEqualTo(200);
        assertThat(second.json().get("items").size()).isEqualTo(1);
        assertThat(second.json().get("items").get(0).get("name").asString()).isEqualTo("Regla");
        assertThat(second.json().get("totalElements").asInt()).isEqualTo(3);
        assertThat(second.json().get("totalPages").asInt()).isEqualTo(2);
        assertThat(owner.get(BASE + "?size=0").status()).isEqualTo(400);
        assertThat(owner.get(BASE + "?size=101").status()).isEqualTo(400);
        assertThat(owner.get(BASE + "?page=-1").status()).isEqualTo(400);
        assertThat(owner.get(BASE + "?status=DELETED").status()).isEqualTo(400);
    }

    @Test
    void archiveIsLogicalIdempotentAndBlocksEdits() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        String id = owner.postJson(BASE, product(sku(), "A archivar", "10")).json().get("id").asString();

        assertThat(owner.delete(BASE + "/" + id).status()).isEqualTo(204);
        assertThat(owner.delete(BASE + "/" + id).status()).as("idempotente").isEqualTo(204);

        assertThat(admin.queryForObject("SELECT status FROM product WHERE id = ?::uuid", String.class, id)).isEqualTo("ARCHIVED");
        assertThat(owner.get(BASE).json().get("totalElements").asInt()).isZero();
        assertThat(owner.get(BASE + "?status=ARCHIVED").json().get("totalElements").asInt()).isEqualTo(1);
        assertThat(owner.get(BASE + "/" + id).json().get("status").asString()).isEqualTo("ARCHIVED");
        assertThat(owner.patchJson(BASE + "/" + id, "{\"name\":\"Nuevo\"}").status()).isEqualTo(409);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'PRODUCT_ARCHIVED' AND entity_id = ?::uuid",
                Integer.class, id)).as("un solo evento por archivado").isEqualTo(1);
    }

    @Test
    void writesAreAuditedAtomicallyWithAllowedMetadataOnly() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        String sku = sku();
        String id = owner.postJson(BASE, product(sku, "Nombre sensible-ficticio", "10")).json().get("id").asString();
        owner.patchJson(BASE + "/" + id, "{\"price\":20,\"description\":\"Descripcion larga confidencial\"}");
        owner.delete(BASE + "/" + id);

        List<Map<String, Object>> events = admin.queryForList(
                "SELECT action, tenant_id, actor_user_id, outcome, request_id, metadata::text AS metadata, data_origin "
                        + "FROM audit_log WHERE entity_type = 'product' AND entity_id = ?::uuid ORDER BY created_at", id);
        assertThat(events).extracting(e -> e.get("action"))
                .containsExactly("PRODUCT_CREATED", "PRODUCT_UPDATED", "PRODUCT_ARCHIVED");
        assertThat(events).allSatisfy(e -> {
            assertThat(e.get("tenant_id")).isEqualTo(store.tenantId());
            assertThat(e.get("actor_user_id")).isEqualTo(store.owner().id());
            assertThat(e.get("outcome")).isEqualTo("SUCCESS");
            assertThat(e.get("request_id")).isNotNull();
            assertThat(e.get("data_origin")).isEqualTo("synthetic");
            assertThat(e.get("metadata").toString()).doesNotContain("Nombre sensible").doesNotContain("confidencial");
        });
        assertThat(events.get(1).get("metadata").toString()).contains("changed_fields").contains("price").contains("description");
    }

    @Test
    void failedWriteLeavesNoAuditRowBehind() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        String sku = sku();
        owner.postJson(BASE, product(sku, "Uno", "10"));
        int before = admin.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id = ?", Integer.class, store.tenantId());

        assertThat(owner.postJson(BASE, product(sku, "Repetido", "10")).status()).isEqualTo(409);

        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id = ?", Integer.class, store.tenantId()))
                .isEqualTo(before);
    }

    @Test
    void anonymousAndUnknownRoutesAreDeniedByDefault() {
        ApiClient anonymous = client();
        assertThat(anonymous.get(BASE).status()).isEqualTo(401);
        assertThat(anonymous.postJsonWithoutCsrf(BASE, "{}").status()).as("sin CSRF").isEqualTo(403);
        assertThat(anonymous.postJson(BASE, "{}").status()).as("con CSRF pero sin sesion").isEqualTo(401);
        assertThat(anonymous.get("/actuator/info").status()).isEqualTo(401);
        assertThat(anonymous.get("/actuator/env").status()).isEqualTo(401);
        assertThat(anonymous.get("/error").status()).isEqualTo(401);
        assertThat(anonymous.get("/cualquier-cosa").status()).isEqualTo(401);
        assertThat(anonymous.get("/v3/api-docs").status()).as("OpenAPI no es publico fuera de local").isEqualTo(401);
        assertThat(anonymous.get("/actuator/health").status()).isEqualTo(200);

        ApiClient owner = loggedIn(data.createBookstore().owner().email());
        assertThat(owner.get("/api/v1/no-existe").status()).isEqualTo(404);
        assertThat(owner.get("/actuator/info").status()).as("autenticado tampoco").isEqualTo(403);
    }

    @Test
    void membershipRemovedOrRoleChangedInvalidatesTheSessionOnTheNextRequest() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        ApiClient staff = loggedIn(store.staff().email());
        assertThat(owner.get(BASE).status()).isEqualTo(200);

        admin.update("DELETE FROM tenant_membership WHERE user_id = ?", store.staff().id());
        assertThat(staff.get(BASE).status()).isEqualTo(401);
        assertThat(staff.get("/api/v1/auth/me").status()).isEqualTo(401);

        admin.update("UPDATE tenant_membership SET role = 'BOOKSTORE_STAFF' WHERE user_id = ?", store.owner().id());
        assertThat(owner.postJson(BASE, product(sku(), "X", "1")).status()).as("rol cambiado: sesion invalida").isEqualTo(401);
    }

    @Test
    void disabledUserOrSuspendedTenantLosesAccessImmediately() {
        TestData.Bookstore disabledCase = data.createBookstore();
        ApiClient owner1 = loggedIn(disabledCase.owner().email());
        admin.update("UPDATE app_user SET status = 'DISABLED' WHERE id = ?", disabledCase.owner().id());
        assertThat(owner1.get(BASE).status()).isEqualTo(401);

        TestData.Bookstore suspendedCase = data.createBookstore();
        ApiClient owner2 = loggedIn(suspendedCase.owner().email());
        admin.update("UPDATE tenant SET status = 'SUSPENDED' WHERE id = ?", suspendedCase.tenantId());
        assertThat(owner2.get(BASE).status()).isEqualTo(401);
        assertThat(client().login(suspendedCase.owner().email(), TestData.PASSWORD).status()).isEqualTo(401);
    }
}
