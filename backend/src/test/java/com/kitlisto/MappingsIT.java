package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Equivalencias (Fase 3c): lectura con cobertura, reemplazo por articulo, validaciones, permisos y aislamiento. */
class MappingsIT extends AbstractApiIT {

    private static final String BASE = "/api/v1/bookstore/mappings/";

    /** Institucion verificada con una lista publicada de 3 articulos (1 y 3 obligatorios). */
    private record Fixture(TestData.Institution institution, UUID listId, UUID versionId) {
    }

    private Fixture publishedList(String institutionStatus) {
        TestData.Institution institution = data.createInstitution(institutionStatus);
        UUID year = data.createAcademicYear(institution.tenantId(), 2027);
        UUID grade = data.createGrade(institution.tenantId(), "INICIAL", "Sala de 4");
        UUID[] ids = data.createList(institution.tenantId(), year, grade, null, false);
        addItem(institution.tenantId(), ids[1], 2, "ARTE", "Témperas ficticias", false);
        addItem(institution.tenantId(), ids[1], 3, "ESCRITURA", "Lápiz ficticio", true);
        admin.update("UPDATE school_list_version SET status = 'PUBLISHED', published_at = now() WHERE id = ?", ids[1]);
        return new Fixture(institution, ids[0], ids[1]);
    }

    private void addItem(UUID tenantId, UUID versionId, int position, String category, String description,
                         boolean mandatory) {
        admin.update("INSERT INTO school_list_item (tenant_id, version_id, position, category, description, quantity, "
                + "mandatory, data_origin) VALUES (?, ?, ?, ?, ?, 1, ?, 'synthetic')", tenantId, versionId, position,
                category, description, mandatory);
    }

    /** Publica la version 2 (con un articulo) y deja la 1 como SUPERSEDED. */
    private UUID publishNewVersion(Fixture f) {
        UUID v2 = UUID.randomUUID();
        admin.update("UPDATE school_list_version SET status = 'SUPERSEDED' WHERE id = ?", f.versionId());
        admin.update("INSERT INTO school_list_version (id, tenant_id, list_id, version_number, data_origin) "
                + "VALUES (?, ?, ?, 2, 'synthetic')", v2, f.institution().tenantId(), f.listId());
        addItem(f.institution().tenantId(), v2, 1, "CUADERNOS", "Cuaderno ficticio v2", true);
        admin.update("UPDATE school_list_version SET status = 'PUBLISHED', published_at = now() WHERE id = ?", v2);
        return v2;
    }

    private static String body(UUID primary, UUID... substitutes) {
        StringBuilder json = new StringBuilder("{\"primaryProductId\":")
                .append(primary == null ? "null" : "\"" + primary + "\"").append(",\"substituteProductIds\":[");
        for (int i = 0; i < substitutes.length; i++) {
            json.append(i == 0 ? "" : ",").append('"').append(substitutes[i]).append('"');
        }
        return json.append("]}").toString();
    }

    private static String sku() {
        return "MAP-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String code(ApiClient.Response response) {
        return response.json().get("code").asString();
    }

    @Test
    void ownerMapsItemsAndCoverageIsReported() {
        Fixture f = publishedList("VERIFIED");
        TestData.Bookstore store = data.createBookstore();
        UUID cuaderno = data.createProduct(store.tenantId(), sku(), "Cuaderno A");
        UUID otro = data.createProduct(store.tenantId(), sku(), "Cuaderno B");
        UUID tercero = data.createProduct(store.tenantId(), sku(), "Cuaderno C");
        ApiClient owner = loggedIn(store.owner().email());

        JsonNode empty = owner.get(BASE + f.versionId()).json();
        assertThat(empty.get("current").asBoolean()).isTrue();
        assertThat(empty.get("coverage").toString()).isEqualTo("{\"totalItems\":3,\"mappedItems\":0,\"mandatoryUnmapped\":2}");
        assertThat(empty.get("items").get(0).get("primary").isNull()).isTrue();

        ApiClient.Response saved = owner.putJson(BASE + f.versionId() + "/items/1", body(cuaderno, tercero, otro));
        assertThat(saved.status()).as(saved.body()).isEqualTo(200);
        assertThat(saved.json().get("primary").get("name").asString()).isEqualTo("Cuaderno A");
        assertThat(saved.json().get("primary").get("price").asString()).isEqualTo("1000.00");
        assertThat(saved.json().get("substitutes").get(0).get("name").asString()).as("orden").isEqualTo("Cuaderno C");

        JsonNode read = owner.get(BASE + f.versionId()).json();
        assertThat(read.get("coverage").toString()).isEqualTo("{\"totalItems\":3,\"mappedItems\":1,\"mandatoryUnmapped\":1}");
        JsonNode item = read.get("items").get(0);
        assertThat(item.get("description").asString()).isEqualTo("Cuaderno ficticio");
        assertThat(item.get("substitutes").get(0).get("id").asString()).isEqualTo(tercero.toString());
        assertThat(item.get("substitutes").get(1).get("id").asString()).isEqualTo(otro.toString());

        // Reemplazo: sin sustitutos y con otro principal.
        assertThat(owner.putJson(BASE + f.versionId() + "/items/1", body(otro)).status()).isEqualTo(200);
        assertThat(admin.queryForObject("SELECT count(*) FROM product_mapping WHERE tenant_id = ?", Integer.class,
                store.tenantId())).isEqualTo(1);
        // Borrado: vacio.
        assertThat(owner.putJson(BASE + f.versionId() + "/items/1", body(null)).status()).isEqualTo(200);
        assertThat(owner.get(BASE + f.versionId()).json().get("coverage").get("mappedItems").asInt()).isZero();

        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id = ? AND action = 'MAPPING_UPDATED' "
                + "AND entity_id = ? AND metadata->>'item_position' = '1'", Integer.class, store.tenantId(), f.versionId()))
                .isEqualTo(3);
    }

    @Test
    void invalidMappingsAreRejected() {
        Fixture f = publishedList("VERIFIED");
        TestData.Bookstore store = data.createBookstore();
        TestData.Bookstore other = data.createBookstore();
        UUID mine = data.createProduct(store.tenantId(), sku(), "Propio");
        UUID archived = data.createProduct(store.tenantId(), sku(), "Archivado");
        admin.update("UPDATE product SET status = 'ARCHIVED' WHERE id = ?", archived);
        UUID foreign = data.createProduct(other.tenantId(), sku(), "Ajeno");
        ApiClient owner = loggedIn(store.owner().email());
        String item = BASE + f.versionId() + "/items/1";

        assertThat(code(owner.putJson(item, body(null, mine)))).as("sustituto sin principal").isEqualTo("MAPPING_INVALID");
        assertThat(code(owner.putJson(item, body(mine, mine)))).as("repetido").isEqualTo("MAPPING_INVALID");
        assertThat(code(owner.putJson(item, body(foreign)))).as("de otra libreria").isEqualTo("MAPPING_INVALID");
        assertThat(code(owner.putJson(item, body(UUID.randomUUID())))).as("inexistente").isEqualTo("MAPPING_INVALID");
        assertThat(code(owner.putJson(item, body(archived)))).as("archivado").isEqualTo("MAPPING_INVALID");
        UUID[] six = new UUID[6];
        for (int i = 0; i < 6; i++) {
            six[i] = data.createProduct(store.tenantId(), sku(), "S" + i);
        }
        ApiClient.Response tooMany = owner.putJson(item, body(mine, six));
        assertThat(tooMany.status()).isEqualTo(400);
        assertThat(owner.putJson(item, "{\"primaryProductId\":null,\"tenantId\":\"x\"}").status()).isEqualTo(400);
        assertThat(owner.putJson(item, "{\"primaryProductId\":\"no-uuid\"}").status()).isEqualTo(400);

        assertThat(owner.putJson(BASE + f.versionId() + "/items/9", body(mine)).status()).as("posicion inexistente").isEqualTo(404);
        assertThat(owner.putJson(BASE + f.versionId() + "/items/0", body(mine)).status()).isEqualTo(400);
        assertThat(owner.putJson(BASE + UUID.randomUUID() + "/items/1", body(mine)).status()).isEqualTo(404);
        assertThat(admin.queryForObject("SELECT count(*) FROM product_mapping WHERE tenant_id = ?", Integer.class,
                store.tenantId())).isZero();
    }

    @Test
    void archivingAMappedProductKeepsTheLinkAndShowsItsStatus() {
        Fixture f = publishedList("VERIFIED");
        TestData.Bookstore store = data.createBookstore();
        UUID product = data.createProduct(store.tenantId(), sku(), "Se archivara");
        ApiClient owner = loggedIn(store.owner().email());
        assertThat(owner.putJson(BASE + f.versionId() + "/items/2", body(product)).status()).isEqualTo(200);
        assertThat(owner.delete("/api/v1/bookstore/catalog/products/" + product).status()).isEqualTo(204);

        JsonNode item = owner.get(BASE + f.versionId()).json().get("items").get(1);
        assertThat(item.get("primary").get("status").asString()).isEqualTo("ARCHIVED");
    }

    @Test
    void supersededVersionsAreReadOnlyAndInvisibleVersionsAre404() {
        Fixture f = publishedList("VERIFIED");
        TestData.Bookstore store = data.createBookstore();
        UUID product = data.createProduct(store.tenantId(), sku(), "Producto");
        ApiClient owner = loggedIn(store.owner().email());
        assertThat(owner.putJson(BASE + f.versionId() + "/items/1", body(product)).status()).isEqualTo(200);

        UUID v2 = publishNewVersion(f);
        JsonNode old = owner.get(BASE + f.versionId()).json();
        assertThat(old.get("current").asBoolean()).isFalse();
        assertThat(old.get("coverage").get("mappedItems").asInt()).as("se conserva").isEqualTo(1);
        ApiClient.Response write = owner.putJson(BASE + f.versionId() + "/items/1", body(null));
        assertThat(write.status()).isEqualTo(409);
        assertThat(code(write)).isEqualTo("LIST_VERSION_NOT_CURRENT");
        assertThat(owner.putJson(BASE + v2 + "/items/1", body(product)).status()).isEqualTo(200);

        // Borrador y lista de institucion no verificada: invisibles (404), y la FK no sirve de atajo.
        TestData.Institution verified = f.institution();
        UUID[] draft = data.createList(verified.tenantId(), data.createAcademicYear(verified.tenantId(), 2028),
                data.createGrade(verified.tenantId(), "INICIAL", "Sala de 5"), null, false);
        assertThat(owner.get(BASE + draft[1]).status()).isEqualTo(404);
        assertThat(owner.putJson(BASE + draft[1] + "/items/1", body(product)).status()).isEqualTo(404);

        Fixture pending = publishedList("PENDING");
        assertThat(owner.get(BASE + pending.versionId()).status()).isEqualTo(404);
        assertThat(owner.putJson(BASE + pending.versionId() + "/items/1", body(product)).status()).isEqualTo(404);
    }

    @Test
    void staffReadsAndOtherTenantsSeeNothing() {
        Fixture f = publishedList("VERIFIED");
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        UUID productA = data.createProduct(a.tenantId(), sku(), "Producto de A");
        assertThat(loggedIn(a.owner().email()).putJson(BASE + f.versionId() + "/items/1", body(productA)).status())
                .isEqualTo(200);

        ApiClient staffA = loggedIn(a.staff().email());
        assertThat(staffA.get(BASE + f.versionId()).json().get("items").get(0).get("primary").get("name").asString())
                .isEqualTo("Producto de A");
        assertThat(staffA.putJson(BASE + f.versionId() + "/items/1", body(null)).status()).isEqualTo(403);

        ApiClient ownerB = loggedIn(b.owner().email());
        assertThat(ownerB.get(BASE + f.versionId()).json().get("coverage").get("mappedItems").asInt())
                .as("B no ve las equivalencias de A").isZero();
        assertThat(ownerB.putJson(BASE + f.versionId() + "/items/1", body(productA)).json().get("code").asString())
                .as("B no puede usar productos de A").isEqualTo("MAPPING_INVALID");

        ApiClient institution = loggedIn(f.institution().admin().email());
        assertThat(institution.get(BASE + f.versionId()).status()).isEqualTo(403);
        assertThat(client().get(BASE + f.versionId()).status()).isEqualTo(401);
        assertThat(admin.queryForObject("SELECT count(*) FROM product_mapping WHERE list_version_id = ?", Integer.class,
                f.versionId())).isEqualTo(1);
    }
}
