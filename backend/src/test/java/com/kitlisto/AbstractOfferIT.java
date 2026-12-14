package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Datos y atajos compartidos por las pruebas de ofertas (solo datos sinteticos). */
abstract class AbstractOfferIT extends AbstractApiIT {

    protected static final String OFFERS = "/api/v1/bookstore/offers";

    /**
     * Lista publicada (1: Cuaderno x2 obligatorio, 2: Témperas opcional, 3: Lápiz obligatorio) y una libreria con
     * productos, equivalencias de los articulos 1 (principal + sustituto) y 2, y una sucursal.
     */
    protected record Fixture(TestData.Institution institution, UUID listId, UUID versionId, TestData.Bookstore store,
                           ApiClient owner, UUID cuaderno, UUID cuadernoAlt, UUID temperas, UUID lapiz, String storeId) {
    }

    protected Fixture fixture() {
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

    protected void addItem(UUID tenantId, UUID versionId, int position, String category, String description,
                         boolean mandatory) {
        admin.update("INSERT INTO school_list_item (tenant_id, version_id, position, category, description, quantity, "
                + "mandatory, data_origin) VALUES (?, ?, ?, ?, ?, 1, ?, 'synthetic')", tenantId, versionId, position,
                category, description, mandatory);
    }

    protected UUID product(TestData.Bookstore store, String name, String price) {
        UUID id = data.createProduct(store.tenantId(), "OF-" + UUID.randomUUID().toString().substring(0, 8), name);
        admin.update("UPDATE product SET price = ?::numeric WHERE id = ?", price, id);
        return id;
    }

    protected static void map(ApiClient owner, UUID versionId, int position, UUID primary, UUID... substitutes) {
        List<String> subs = new ArrayList<>();
        for (UUID s : substitutes) {
            subs.add("\"" + s + "\"");
        }
        ApiClient.Response r = owner.putJson("/api/v1/bookstore/mappings/" + versionId + "/items/" + position,
                "{\"primaryProductId\":\"" + primary + "\",\"substituteProductIds\":[" + String.join(",", subs) + "]}");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
    }

    protected static ApiClient.Response create(ApiClient api, UUID versionId, boolean fromMappings) {
        return api.postJson(OFFERS, "{\"listVersionId\":\"" + versionId + "\",\"title\":\" Kit Sala de 4 \","
                + "\"fromMappings\":" + fromMappings + "}");
    }

    protected static String settings(int revision, String price, String storeId, String deposit, String validUntil) {
        return "{\"revision\":" + revision + ",\"title\":\"Kit completo\",\"description\":\"Descripción ficticia\","
                + "\"price\":" + price + ",\"validFrom\":\"2027-01-10\",\"validUntil\":" + validUntil
                + ",\"storeIds\":[" + (storeId == null ? "" : "\"" + storeId + "\"") + "],\"payAtStore\":true,"
                + "\"deposit\":" + deposit + ",\"payOnline\":false}";
    }

    protected static String items(int revision, String... lines) {
        return "{\"revision\":" + revision + ",\"items\":[" + String.join(",", lines) + "]}";
    }

    protected static String line(int position, UUID product, int quantity) {
        return "{\"position\":" + position + ",\"productId\":\"" + product + "\",\"quantity\":" + quantity + "}";
    }

    protected static List<String> missing(JsonNode detail) {
        List<String> codes = new ArrayList<>();
        detail.get("readiness").get("missing").forEach(c -> codes.add(c.asString()));
        return codes;
    }

    protected static String code(ApiClient.Response r) {
        return r.json().get("code").asString();
    }

    /** Oferta completa (revision 2): articulos 1 (Cuaderno A x2) y 3 (Lapiz x1), sucursal, precio y pago en local. */
    protected String readyOffer(Fixture f) {
        map(f.owner(), f.versionId(), 3, f.lapiz());
        String id = create(f.owner(), f.versionId(), false).json().get("offer").get("id").asString();
        assertThat(f.owner().putJson(OFFERS + "/" + id + "/items",
                items(0, line(1, f.cuaderno(), 2), line(3, f.lapiz(), 1))).status()).isEqualTo(200);
        ApiClient.Response s = f.owner().putJson(OFFERS + "/" + id,
                settings(1, "\"2000.00\"", f.storeId(), "null", "\"2027-03-31\""));
        assertThat(s.status()).as(s.body()).isEqualTo(200);
        assertThat(s.json().get("readiness").get("ready").asBoolean()).isTrue();
        return id;
    }

    protected static ApiClient.Response publish(ApiClient api, String id, int revision) {
        return api.postJson(OFFERS + "/" + id + "/publish", "{\"revision\":" + revision + "}");
    }

    protected static ApiClient.Response stock(ApiClient api, String id, int expected, int value) {
        return api.patchJson(OFFERS + "/" + id + "/stock",
                "{\"expectedAvailableKits\":" + expected + ",\"availableKits\":" + value + "}");
    }

    protected static ApiClient.Response action(ApiClient api, String id, String action) {
        return api.send("POST", OFFERS + "/" + id + "/" + action, null, true);
    }
}
