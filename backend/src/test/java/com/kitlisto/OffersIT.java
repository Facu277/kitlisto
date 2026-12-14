package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Ofertas en borrador (Fase 4a): kit desde equivalencias, datos comerciales, validaciones, permisos y aislamiento. */
class OffersIT extends AbstractApiIT {

    private static final String OFFERS = "/api/v1/bookstore/offers";

    /**
     * Lista publicada (1: Cuaderno x2 obligatorio, 2: Témperas opcional, 3: Lápiz obligatorio) y una libreria con
     * productos, equivalencias de los articulos 1 (principal + sustituto) y 2, y una sucursal.
     */
    private record Fixture(TestData.Institution institution, UUID listId, UUID versionId, TestData.Bookstore store,
                           ApiClient owner, UUID cuaderno, UUID cuadernoAlt, UUID temperas, UUID lapiz, String storeId) {
    }

    private Fixture fixture() {
        TestData.Institution institution = data.createInstitution("VERIFIED");
        UUID year = data.createAcademicYear(institution.tenantId(), 2027);
        UUID grade = data.createGrade(institution.tenantId(), "INICIAL", "Sala de 4");
        UUID[] ids = data.createList(institution.tenantId(), year, grade, null, false);
        addItem(institution.tenantId(), ids[1], 2, "ARTE", "Témperas ficticias", false);
        addItem(institution.tenantId(), ids[1], 3, "ESCRITURA", "Lápiz ficticio", true);
        admin.update("UPDATE school_list_version SET status = 'PUBLISHED', published_at = now() WHERE id = ?", ids[1]);

        TestData.Bookstore store = data.createBookstore();
        UUID cuaderno = product(store, "Cuaderno A", "1000.00");
        UUID cuadernoAlt = product(store, "Cuaderno B", "1200.00");
        UUID temperas = product(store, "Témperas", "2500.50");
        UUID lapiz = product(store, "Lápiz", "300.00");
        ApiClient owner = loggedIn(store.owner().email());
        map(owner, ids[1], 1, cuaderno, cuadernoAlt);
        map(owner, ids[1], 2, temperas);
        ApiClient.Response created = owner.postJson("/api/v1/bookstore/stores",
                "{\"name\":\"Sucursal Centro\",\"addressLine\":\"Calle Ficticia 123\",\"city\":\"Ciudad Ejemplo\","
                        + "\"province\":\"JUJUY\"}");
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        return new Fixture(institution, ids[0], ids[1], store, owner, cuaderno, cuadernoAlt, temperas, lapiz,
                created.json().get("id").asString());
    }

    private void addItem(UUID tenantId, UUID versionId, int position, String category, String description,
                         boolean mandatory) {
        admin.update("INSERT INTO school_list_item (tenant_id, version_id, position, category, description, quantity, "
                + "mandatory, data_origin) VALUES (?, ?, ?, ?, ?, 1, ?, 'synthetic')", tenantId, versionId, position,
                category, description, mandatory);
    }

    private UUID product(TestData.Bookstore store, String name, String price) {
        UUID id = data.createProduct(store.tenantId(), "OF-" + UUID.randomUUID().toString().substring(0, 8), name);
        admin.update("UPDATE product SET price = ?::numeric WHERE id = ?", price, id);
        return id;
    }

    private static void map(ApiClient owner, UUID versionId, int position, UUID primary, UUID... substitutes) {
        List<String> subs = new ArrayList<>();
        for (UUID s : substitutes) {
            subs.add("\"" + s + "\"");
        }
        ApiClient.Response r = owner.putJson("/api/v1/bookstore/mappings/" + versionId + "/items/" + position,
                "{\"primaryProductId\":\"" + primary + "\",\"substituteProductIds\":[" + String.join(",", subs) + "]}");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
    }

    private static ApiClient.Response create(ApiClient api, UUID versionId, boolean fromMappings) {
        return api.postJson(OFFERS, "{\"listVersionId\":\"" + versionId + "\",\"title\":\" Kit Sala de 4 \","
                + "\"fromMappings\":" + fromMappings + "}");
    }

    private static String settings(int revision, String price, String storeId, String deposit, String validUntil) {
        return "{\"revision\":" + revision + ",\"title\":\"Kit completo\",\"description\":\"Descripción ficticia\","
                + "\"price\":" + price + ",\"validFrom\":\"2027-01-10\",\"validUntil\":" + validUntil
                + ",\"storeIds\":[" + (storeId == null ? "" : "\"" + storeId + "\"") + "],\"payAtStore\":true,"
                + "\"deposit\":" + deposit + ",\"payOnline\":false}";
    }

    private static String items(int revision, String... lines) {
        return "{\"revision\":" + revision + ",\"items\":[" + String.join(",", lines) + "]}";
    }

    private static String line(int position, UUID product, int quantity) {
        return "{\"position\":" + position + ",\"productId\":\"" + product + "\",\"quantity\":" + quantity + "}";
    }

    private static List<String> missing(JsonNode detail) {
        List<String> codes = new ArrayList<>();
        detail.get("readiness").get("missing").forEach(c -> codes.add(c.asString()));
        return codes;
    }

    private static String code(ApiClient.Response r) {
        return r.json().get("code").asString();
    }

    @Test
    void createFromMappingsThenCompleteSettingsAndItemsUntilReady() {
        Fixture f = fixture();
        ApiClient.Response created = create(f.owner(), f.versionId(), true);
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        JsonNode detail = created.json();
        String id = detail.get("offer").get("id").asString();
        assertThat(created.header("Location")).contains(OFFERS + "/" + id);
        assertThat(detail.get("offer").get("status").asString()).isEqualTo("DRAFT");
        assertThat(detail.get("offer").get("title").asString()).isEqualTo("Kit Sala de 4");
        assertThat(detail.get("offer").get("revision").asInt()).isZero();
        assertThat(detail.get("listCurrent").asBoolean()).isTrue();
        // Precarga: articulo 1 (cantidad de la lista = 2) y 2; el 3 no tiene equivalencia.
        JsonNode item1 = detail.get("items").get(0);
        assertThat(item1.get("product").get("id").asString()).isEqualTo(f.cuaderno().toString());
        assertThat(item1.get("quantity").asInt()).isEqualTo(2);
        assertThat(item1.get("options")).hasSize(2);
        assertThat(detail.get("items").get(2).get("product").isNull()).isTrue();
        assertThat(detail.get("suggestedPrice").asString()).isEqualTo("4500.50");
        assertThat(missing(detail)).containsExactly("MANDATORY_ITEMS_MISSING", "PRICE_MISSING", "STORE_MISSING",
                "PAYMENT_MISSING", "VALIDITY_MISSING");
        assertThat(detail.get("readiness").get("mandatoryMissing").asInt()).isEqualTo(1);

        ApiClient.Response withSettings = f.owner().putJson(OFFERS + "/" + id,
                settings(0, "\"20000.00\"", f.storeId(), "{\"type\":\"PERCENT\",\"value\":20}", "\"2027-03-31\""));
        assertThat(withSettings.status()).as(withSettings.body()).isEqualTo(200);
        assertThat(withSettings.json().get("offer").get("price").asString()).isEqualTo("20000.00");
        assertThat(withSettings.json().get("offer").get("deposit").get("value").asString()).isEqualTo("20.00");
        assertThat(withSettings.json().get("storeIds").get(0).asString()).isEqualTo(f.storeId());
        assertThat(missing(withSettings.json())).containsExactly("MANDATORY_ITEMS_MISSING");

        // Falta el articulo 3 obligatorio: se mapea y se arma el kit con el sustituto del 1.
        map(f.owner(), f.versionId(), 3, f.lapiz());
        ApiClient.Response withItems = f.owner().putJson(OFFERS + "/" + id + "/items",
                items(1, line(3, f.lapiz(), 4), line(1, f.cuadernoAlt(), 2)));
        assertThat(withItems.status()).as(withItems.body()).isEqualTo(200);
        JsonNode ready = withItems.json();
        assertThat(ready.get("offer").get("revision").asInt()).isEqualTo(2);
        assertThat(ready.get("suggestedPrice").asString()).isEqualTo("3600.00");
        assertThat(ready.get("items").get(1).get("product").isNull()).as("opcional fuera del kit").isTrue();
        assertThat(ready.get("readiness").get("ready").asBoolean()).isTrue();

        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id = ?::uuid AND action LIKE 'OFFER_%'",
                Integer.class, id)).isEqualTo(3);
        assertThat(admin.queryForObject("SELECT metadata::text FROM audit_log WHERE entity_id = ?::uuid "
                + "AND action = 'OFFER_UPDATED' AND metadata->>'section' = 'settings'", String.class, id))
                .doesNotContain("Kit completo").doesNotContain("ficticia");

        JsonNode list = f.owner().get(OFFERS + "?status=DRAFT").json();
        assertThat(list.get("totalElements").asInt()).isEqualTo(1);
        assertThat(list.get("items").get(0).get("lineCount").asInt()).isEqualTo(2);
        assertThat(list.get("items").get(0).get("list").get("versionId").asString()).isEqualTo(f.versionId().toString());
        assertThat(f.owner().get(OFFERS + "?listVersionId=" + UUID.randomUUID()).json().get("totalElements").asInt()).isZero();
    }

    @Test
    void severalOffersPerListAndEmptyDraftWithoutMappings() {
        Fixture f = fixture();
        JsonNode empty = create(f.owner(), f.versionId(), false).json();
        assertThat(empty.get("suggestedPrice").asString()).isEqualTo("0.00");
        assertThat(missing(empty)).contains("NO_ITEMS", "MANDATORY_ITEMS_MISSING");
        assertThat(create(f.owner(), f.versionId(), true).status()).isEqualTo(201);
        assertThat(f.owner().get(OFFERS + "?listVersionId=" + f.versionId()).json().get("totalElements").asInt())
                .isEqualTo(2);
    }

    @Test
    void invalidItemsAndSettingsAreRejected() {
        Fixture f = fixture();
        String id = create(f.owner(), f.versionId(), false).json().get("offer").get("id").asString();
        String itemsUrl = OFFERS + "/" + id + "/items";
        UUID unmapped = product(f.store(), "Sin equivalencia", "10.00");
        TestData.Bookstore other = data.createBookstore();
        UUID foreign = data.createProduct(other.tenantId(), "AJ-" + UUID.randomUUID().toString().substring(0, 6), "Ajeno");

        assertThat(code(f.owner().putJson(itemsUrl, items(0, line(1, unmapped, 1))))).as("fuera de equivalencias")
                .isEqualTo("OFFER_INVALID");
        assertThat(code(f.owner().putJson(itemsUrl, items(0, line(1, foreign, 1))))).isEqualTo("OFFER_INVALID");
        assertThat(code(f.owner().putJson(itemsUrl, items(0, line(9, f.cuaderno(), 1))))).as("posicion inexistente")
                .isEqualTo("OFFER_INVALID");
        assertThat(code(f.owner().putJson(itemsUrl, items(0, line(1, f.cuaderno(), 1), line(1, f.cuadernoAlt(), 1)))))
                .as("articulo repetido").isEqualTo("OFFER_INVALID");
        assertThat(f.owner().putJson(itemsUrl, items(0, line(1, f.cuaderno(), 0))).status()).isEqualTo(400);
        assertThat(f.owner().putJson(itemsUrl, items(0, line(1, f.cuaderno(), 1000))).status()).isEqualTo(400);
        admin.update("UPDATE product SET status = 'ARCHIVED' WHERE id = ?", f.cuadernoAlt());
        assertThat(code(f.owner().putJson(itemsUrl, items(0, line(1, f.cuadernoAlt(), 1))))).as("archivado")
                .isEqualTo("OFFER_INVALID");

        String url = OFFERS + "/" + id;
        assertThat(code(f.owner().putJson(url, settings(0, "\"100.00\"", f.storeId(),
                "{\"type\":\"FIXED\",\"value\":100}", "\"2027-03-31\"")))).as("seña >= precio").isEqualTo("OFFER_INVALID");
        assertThat(code(f.owner().putJson(url, settings(0, "\"100.00\"", f.storeId(),
                "{\"type\":\"PERCENT\",\"value\":12.5}", "\"2027-03-31\"")))).as("porcentaje no entero").isEqualTo("OFFER_INVALID");
        assertThat(code(f.owner().putJson(url, settings(0, "\"100.00\"", f.storeId(),
                "{\"type\":\"PERCENT\",\"value\":100}", "\"2027-03-31\"")))).isEqualTo("OFFER_INVALID");
        assertThat(code(f.owner().putJson(url, settings(0, "\"100.00\"", f.storeId(), "null", "\"2027-01-01\""))))
                .as("fin antes del inicio").isEqualTo("OFFER_INVALID");
        assertThat(code(f.owner().putJson(url, settings(0, "\"100.00\"", UUID.randomUUID().toString(), "null",
                "\"2027-03-31\"")))).as("sucursal inexistente").isEqualTo("OFFER_INVALID");
        assertThat(f.owner().putJson(url, settings(0, "\"-1\"", null, "null", "null")).status()).isEqualTo(400);
        assertThat(f.owner().putJson(url, settings(0, "\"1.234\"", null, "null", "null")).status()).isEqualTo(400);
        assertThat(f.owner().putJson(url, "{\"revision\":0,\"title\":\"X\",\"status\":\"PUBLISHED\"}").status())
                .as("estado desde el cliente").isEqualTo(400);
        assertThat(f.owner().putJson(url, "{\"revision\":0,\"title\":\"X\",\"availableKits\":5}").status()).isEqualTo(400);

        JsonNode unchanged = f.owner().get(url).json();
        assertThat(unchanged.get("offer").get("revision").asInt()).as("nada se guardo").isZero();
        assertThat(unchanged.get("offer").get("price").isNull()).isTrue();
    }

    @Test
    void staleRevisionIsAConflict() {
        Fixture f = fixture();
        String id = create(f.owner(), f.versionId(), true).json().get("offer").get("id").asString();
        assertThat(f.owner().putJson(OFFERS + "/" + id, settings(0, "\"100.00\"", null, "null", "null")).status())
                .isEqualTo(200);
        ApiClient.Response stale = f.owner().putJson(OFFERS + "/" + id + "/items", items(0));
        assertThat(stale.status()).isEqualTo(409);
        assertThat(code(stale)).isEqualTo("REVISION_CONFLICT");
        assertThat(f.owner().get(OFFERS + "/" + id).json().get("items").get(0).get("product").isNull()).isFalse();
    }

    @Test
    void offersOnlyOnTheCurrentVisibleVersion() {
        Fixture f = fixture();
        String id = create(f.owner(), f.versionId(), true).json().get("offer").get("id").asString();

        // Nueva version publicada: no se crean ofertas sobre la anterior; la existente queda marcada.
        UUID v2 = UUID.randomUUID();
        admin.update("UPDATE school_list_version SET status = 'SUPERSEDED' WHERE id = ?", f.versionId());
        admin.update("INSERT INTO school_list_version (id, tenant_id, list_id, version_number, data_origin) "
                + "VALUES (?, ?, ?, 2, 'synthetic')", v2, f.institution().tenantId(), f.listId());
        addItem(f.institution().tenantId(), v2, 1, "CUADERNOS", "Cuaderno v2", true);
        admin.update("UPDATE school_list_version SET status = 'PUBLISHED', published_at = now() WHERE id = ?", v2);
        ApiClient.Response old = create(f.owner(), f.versionId(), false);
        assertThat(old.status()).isEqualTo(409);
        assertThat(code(old)).isEqualTo("LIST_VERSION_NOT_CURRENT");
        JsonNode detail = f.owner().get(OFFERS + "/" + id).json();
        assertThat(detail.get("listCurrent").asBoolean()).isFalse();
        assertThat(missing(detail)).contains("LIST_NOT_CURRENT");

        // Institucion suspendida: la oferta se lee, pero el kit no se puede editar.
        admin.update("UPDATE tenant SET status = 'SUSPENDED' WHERE id = ?", f.institution().tenantId());
        JsonNode hidden = f.owner().get(OFFERS + "/" + id).json();
        assertThat(missing(hidden)).contains("LIST_UNAVAILABLE");
        assertThat(hidden.get("list").isNull()).isTrue();
        assertThat(hidden.get("items").get(0).get("product").get("id").asString()).isEqualTo(f.cuaderno().toString());
        ApiClient.Response edit = f.owner().putJson(OFFERS + "/" + id + "/items", items(0));
        assertThat(code(edit)).isEqualTo("LIST_NOT_AVAILABLE");

        assertThat(create(f.owner(), UUID.randomUUID(), false).status()).isEqualTo(404);
    }

    @Test
    void staffReadsAndOtherTenantsCannotSeeOrUseAnything() {
        Fixture f = fixture();
        String id = create(f.owner(), f.versionId(), true).json().get("offer").get("id").asString();

        ApiClient staff = loggedIn(f.store().staff().email());
        assertThat(staff.get(OFFERS + "/" + id).status()).isEqualTo(200);
        assertThat(staff.get(OFFERS).json().get("totalElements").asInt()).isEqualTo(1);
        assertThat(create(staff, f.versionId(), false).status()).isEqualTo(403);
        assertThat(staff.putJson(OFFERS + "/" + id + "/items", items(0)).status()).isEqualTo(403);

        TestData.Bookstore b = data.createBookstore();
        ApiClient ownerB = loggedIn(b.owner().email());
        assertThat(ownerB.get(OFFERS + "/" + id).status()).isEqualTo(404);
        assertThat(ownerB.get(OFFERS).json().get("totalElements").asInt()).isZero();
        assertThat(ownerB.putJson(OFFERS + "/" + id + "/items", items(0)).status()).isEqualTo(404);
        String offerB = create(ownerB, f.versionId(), false).json().get("offer").get("id").asString();
        assertThat(code(ownerB.putJson(OFFERS + "/" + offerB, settings(0, "\"1.00\"", f.storeId(), "null", "null"))))
                .as("sucursal de A").isEqualTo("OFFER_INVALID");
        assertThat(code(ownerB.putJson(OFFERS + "/" + offerB + "/items", items(0, line(1, f.cuaderno(), 1)))))
                .as("producto de A").isEqualTo("OFFER_INVALID");

        ApiClient institution = loggedIn(f.institution().admin().email());
        assertThat(institution.get(OFFERS).status()).isEqualTo(403);
        assertThat(client().get(OFFERS).status()).isEqualTo(401);
    }
}
