package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Importacion CSV del catalogo (Fase 3b): vista previa sin escrituras, todo o nada, permisos y aislamiento. */
class CatalogImportIT extends AbstractApiIT {

    private static final String PRODUCTS = "/api/v1/bookstore/catalog/products";
    private static final String IMPORTS = "/api/v1/bookstore/catalog/imports";
    private static final String PREVIEW = IMPORTS + "/preview";
    private static final String CSV = "text/csv; charset=utf-8";

    private static String prefix() {
        return "T" + UUID.randomUUID().toString().substring(0, 6).toUpperCase() + "-";
    }

    private static ApiClient.Response post(ApiClient api, String path, String csv) {
        return api.postBytes(path, CSV, csv.getBytes(StandardCharsets.UTF_8), true);
    }

    private String createProduct(ApiClient owner, String sku, String name, String category, String brand, String price) {
        ApiClient.Response r = owner.postJson(PRODUCTS, "{\"sku\":\"" + sku + "\",\"name\":\"" + name + "\",\"price\":"
                + price + ",\"category\":\"" + category + "\"" + (brand == null ? "" : ",\"brand\":\"" + brand + "\"") + "}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return r.json().get("id").asString();
    }

    private int countProducts(UUID tenantId) {
        return admin.queryForObject("SELECT count(*) FROM product WHERE tenant_id = ?", Integer.class, tenantId);
    }

    private static List<String> errorCodes(JsonNode report) {
        List<String> codes = new ArrayList<>();
        report.get("errors").forEach(e -> codes.add(e.get("line").asInt() + ":"
                + (e.get("column").isNull() ? "-" : e.get("column").asString()) + ":" + e.get("code").asString()));
        return codes;
    }

    @Test
    void previewReportsCreatesUpdatesAndUnchangedWithoutWriting() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        String p = prefix();
        createProduct(owner, p + "EX1", "Existente", "CUADERNOS", "Marca Ficticia", "100");
        createProduct(owner, p + "EX2", "Original", "OTROS", null, "150");
        int before = countProducts(store.tenantId());

        String csv = "﻿SKU;Nombre;Descripción;Categoría;Marca;Precio\r\n"
                + p + "NEW;Cuaderno nuevo;;Cuadernos;;1500,50\r\n"
                + p + "EX1;Existente;;;;100\r\n"
                + ";;;;;\r\n"
                + p + "EX2;Renombrado;;Arte;;200\r\n";
        ApiClient.Response response = post(owner, PREVIEW, csv);

        assertThat(response.status()).as(response.body()).isEqualTo(200);
        JsonNode report = response.json();
        assertThat(report.get("totalRows").asInt()).isEqualTo(3);
        assertThat(report.get("toCreate").asInt()).isEqualTo(1);
        assertThat(report.get("toUpdate").asInt()).isEqualTo(1);
        assertThat(report.get("unchanged").asInt()).as("celdas opcionales vacias no cambian nada").isEqualTo(1);
        assertThat(report.get("applied").asBoolean()).isFalse();
        assertThat(report.get("errorCount").asInt()).isZero();
        JsonNode update = report.get("rows").get(2);
        assertThat(update.get("line").asInt()).isEqualTo(5);
        assertThat(update.get("action").asString()).isEqualTo("UPDATE");
        assertThat(update.get("changedFields").toString()).contains("name", "category", "price").doesNotContain("brand");

        assertThat(countProducts(store.tenantId())).as("la vista previa no escribe").isEqualTo(before);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id = ? AND action = 'CATALOG_IMPORTED'",
                Integer.class, store.tenantId())).isZero();
    }

    @Test
    void applyCreatesAndUpdatesAndAudits() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        String p = prefix();
        String ex1 = createProduct(owner, p + "EX1", "Existente", "CUADERNOS", "Marca Ficticia", "100");
        String ex2 = createProduct(owner, p + "EX2", "Original", "OTROS", "Marca Vieja", "150");

        String csv = "sku,nombre,descripcion,categoria,marca,precio\n"
                + p + "NEW,\"Cuaderno, rayado\",\"Tapa dura\nespiral\",,,1500.5\n"
                + p + "EX1,Existente,,,,100\n"
                + p + "EX2,Renombrado,,ARTE,,200\n";
        ApiClient.Response response = post(owner, IMPORTS, csv);

        assertThat(response.status()).as(response.body()).isEqualTo(200);
        assertThat(response.json().get("applied").asBoolean()).isTrue();
        assertThat(admin.queryForObject("SELECT name || '|' || description || '|' || category || '|' || price || '|' || status "
                        + "FROM product WHERE tenant_id = ? AND sku = ?", String.class, store.tenantId(), p + "NEW"))
                .isEqualTo("Cuaderno, rayado|Tapa dura\nespiral|OTROS|1500.50|ACTIVE");
        assertThat(admin.queryForObject("SELECT name || '|' || category || '|' || brand || '|' || price FROM product WHERE id = ?::uuid",
                String.class, ex2)).as("marca vacia no se borra").isEqualTo("Renombrado|ARTE|Marca Vieja|200.00");
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id = ?::uuid AND action = 'PRODUCT_UPDATED'",
                Integer.class, ex1)).as("sin cambios => sin evento").isZero();
        assertThat(admin.queryForObject("SELECT metadata->>'source' FROM audit_log WHERE entity_id = ?::uuid "
                + "AND action = 'PRODUCT_UPDATED'", String.class, ex2)).isEqualTo("CSV_IMPORT");
        assertThat(admin.queryForObject("SELECT metadata::text FROM audit_log WHERE tenant_id = ? AND action = 'CATALOG_IMPORTED'",
                String.class, store.tenantId()))
                .contains("\"created\": 1", "\"updated\": 1", "\"unchanged\": 1", "\"total_rows\": 3")
                .doesNotContain("Cuaderno").doesNotContain("Renombrado");

        ApiClient.Response again = post(owner, PREVIEW, csv);
        assertThat(again.json().get("unchanged").asInt()).as("reimportar es idempotente").isEqualTo(3);
    }

    @Test
    void anyRowErrorRejectsTheWholeFileWithoutEchoingValues() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        String p = prefix();
        String archived = createProduct(owner, p + "ARC", "Archivado", "ARTE", null, "10");
        assertThat(owner.delete(PRODUCTS + "/" + archived).status()).isEqualTo(204);
        int before = countProducts(store.tenantId());

        String csv = "sku,nombre,categoria,marca,precio\n"
                + p + "OK,Valido,Arte,,10\n"                       // 2: valida (no debe guardarse)
                + p + "P1,Precio,Arte,,CANARIO123\n"              // 3: precio ilegible
                + p + "P2,Precio,Arte,,1.234,5\n"                 // 4: columna extra con datos
                + p + "C1,Categoria,Juguetes,,10\n"               // 5: categoria desconocida
                + p + "DUP,Uno,,,10\n"                            // 6: SKU repetido
                + p + "DUP,Dos,,,10\n"                            // 7: SKU repetido
                + p + "ARC,Archivado,,,10\n"                      // 8: archivado
                + p + "N1,,,,10\n"                                // 9: nombre obligatorio
                + p + "B1,Marca,,\"" + "m".repeat(81) + "\",10\n" // 10: marca larga
                + "-mal,SKU invalido,,,10\n"                      // 11: sku invalido
                + p + "P3,Precio,,,1234.567\n"                    // 12: 3 decimales
                + p + "P4,Sin precio,,,\n";                       // 13: precio obligatorio

        ApiClient.Response preview = post(owner, PREVIEW, csv);
        assertThat(preview.status()).isEqualTo(200);
        assertThat(errorCodes(preview.json())).containsExactly(
                "3:precio:INVALID_PRICE", "4:-:COLUMN_COUNT", "5:categoria:INVALID_CATEGORY",
                "6:sku:DUPLICATE_SKU", "7:sku:DUPLICATE_SKU", "8:sku:PRODUCT_ARCHIVED", "9:nombre:REQUIRED",
                "10:marca:TOO_LONG", "11:sku:INVALID_SKU", "12:precio:INVALID_PRICE", "13:precio:REQUIRED");
        assertThat(preview.json().get("toCreate").asInt()).isEqualTo(1);

        ApiClient.Response applied = post(owner, IMPORTS, csv);
        assertThat(applied.status()).as(applied.body()).isEqualTo(422);
        assertThat(applied.header("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(applied.json().get("code").asString()).isEqualTo("IMPORT_INVALID");
        assertThat(applied.json().get("report").get("errorCount").asInt()).isEqualTo(11);
        assertThat(applied.body()).doesNotContain("CANARIO123").doesNotContain("Juguetes").doesNotContain("mmmm");
        assertThat(countProducts(store.tenantId())).as("todo o nada").isEqualTo(before);
        assertThat(admin.queryForObject("SELECT status FROM product WHERE id = ?::uuid", String.class, archived))
                .isEqualTo("ARCHIVED");
    }

    @Test
    void fileLevelProblemsAreReported() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());

        assertThat(errorCodes(post(owner, PREVIEW, "codigo,nombre,precio\nA,B,1\n").json())).containsExactly("1:-:INVALID_HEADER");
        assertThat(errorCodes(post(owner, PREVIEW, "sku,nombre\nA,B\n").json())).as("falta precio")
                .containsExactly("1:-:INVALID_HEADER");
        assertThat(errorCodes(post(owner, PREVIEW, "sku,nombre,precio,sku\nA,B,1,A\n").json())).as("columna repetida")
                .containsExactly("1:-:INVALID_HEADER");
        assertThat(errorCodes(post(owner, PREVIEW, "sku,nombre,precio\nA,\"sin cerrar,1\n").json()))
                .containsExactly("2:-:MALFORMED_CSV");
        assertThat(post(owner, PREVIEW, "").json().get("errors").get(0).get("code").asString()).isEqualTo("EMPTY_FILE");
        assertThat(post(owner, PREVIEW, "sku,nombre,precio\n\n").json().get("errors").get(0).get("code").asString())
                .isEqualTo("EMPTY_FILE");

        byte[] latin1 = "sku,nombre,precio\nA,Geometría,1\n".getBytes(StandardCharsets.ISO_8859_1);
        assertThat(owner.postBytes(PREVIEW, CSV, latin1, true).json().get("errors").get(0).get("code").asString())
                .isEqualTo("INVALID_ENCODING");

        StringBuilder many = new StringBuilder("sku,nombre,precio\n");
        for (int i = 0; i < 2001; i++) {
            many.append("S").append(i).append(",N,1\n");
        }
        ApiClient.Response tooMany = post(owner, IMPORTS, many.toString());
        assertThat(tooMany.status()).isEqualTo(422);
        assertThat(tooMany.json().get("report").get("errors").get(0).get("code").asString()).isEqualTo("TOO_MANY_ROWS");

        ApiClient.Response tooLarge = post(owner, PREVIEW, "sku,nombre,precio\n" + "x".repeat(1024 * 1024));
        assertThat(tooLarge.status()).isEqualTo(413);
        assertThat(tooLarge.json().get("code").asString()).isEqualTo("IMPORT_TOO_LARGE");

        assertThat(owner.postRaw(PREVIEW, "text/plain", "sku,nombre,precio\n").status()).isEqualTo(415);
        assertThat(owner.postJson(IMPORTS, "{}").status()).isEqualTo(415);
    }

    @Test
    void onlyTheOwnerCanImportAndCsrfIsRequired() {
        TestData.Bookstore store = data.createBookstore();
        String csv = "sku,nombre,precio\n" + prefix() + "A,Producto,1\n";

        ApiClient staff = loggedIn(store.staff().email());
        assertThat(post(staff, PREVIEW, csv).status()).isEqualTo(403);
        assertThat(post(staff, IMPORTS, csv).status()).isEqualTo(403);

        ApiClient institution = loggedIn(data.createInstitution("VERIFIED").admin().email());
        assertThat(post(institution, PREVIEW, csv).status()).isEqualTo(403);

        ApiClient anonymous = client();
        anonymous.fetchCsrf();
        assertThat(post(anonymous, PREVIEW, csv).status()).isEqualTo(401);

        ApiClient owner = loggedIn(store.owner().email());
        assertThat(owner.postBytes(IMPORTS, CSV, csv.getBytes(StandardCharsets.UTF_8), false).status()).isEqualTo(403);
        assertThat(countProducts(store.tenantId())).isZero();
    }

    @Test
    void skusOfOtherTenantsAreInvisibleAndUntouched() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        String sku = prefix() + "SHARED";
        String productOfB = createProduct(loggedIn(b.owner().email()), sku, "Producto de B", "ARTE", null, "999");

        ApiClient ownerA = loggedIn(a.owner().email());
        String csv = "sku,nombre,precio\n" + sku + ",Producto de A,5\n";
        JsonNode preview = post(ownerA, PREVIEW, csv).json();
        assertThat(preview.get("toCreate").asInt()).as("el SKU de B no existe para A").isEqualTo(1);
        assertThat(post(ownerA, IMPORTS, csv).status()).isEqualTo(200);

        assertThat(admin.queryForObject("SELECT name || '|' || price FROM product WHERE id = ?::uuid", String.class, productOfB))
                .isEqualTo("Producto de B|999.00");
        assertThat(admin.queryForObject("SELECT name FROM product WHERE tenant_id = ? AND sku = ?", String.class,
                a.tenantId(), sku)).isEqualTo("Producto de A");
    }
}
