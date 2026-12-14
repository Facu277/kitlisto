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

/** Catalogo (Fase 3a): categoria, marca, busqueda por nombre/SKU y filtro por categoria. */
class CatalogFieldsIT extends AbstractApiIT {

    private static final String BASE = "/api/v1/bookstore/catalog/products";

    private static String sku() {
        return "SKU-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String product(String sku, String name, String category, String brand) {
        return "{\"sku\":\"" + sku + "\",\"name\":\"" + name + "\",\"price\":100"
                + (category == null ? "" : ",\"category\":\"" + category + "\"")
                + (brand == null ? "" : ",\"brand\":\"" + brand + "\"") + "}";
    }

    private static List<String> names(JsonNode page) {
        List<String> names = new ArrayList<>();
        page.get("items").forEach(item -> names.add(item.get("name").asString()));
        return names;
    }

    @Test
    void categoryAndBrandAreStoredReturnedEditedAndCleared() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());

        ApiClient.Response created = owner.postJson(BASE, product(sku(), "Cuaderno A4", "CUADERNOS", " Marca Ficticia "));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String id = created.json().get("id").asString();
        assertThat(created.json().get("category").asString()).isEqualTo("CUADERNOS");
        assertThat(created.json().get("brand").asString()).isEqualTo("Marca Ficticia");

        ApiClient.Response withoutCategory = owner.postJson(BASE, product(sku(), "Sin categoria", null, null));
        assertThat(withoutCategory.json().get("category").asString()).as("por defecto").isEqualTo("OTROS");
        assertThat(withoutCategory.json().get("brand").isNull()).isTrue();

        ApiClient.Response patched = owner.patchJson(BASE + "/" + id, "{\"category\":\"PAPELERIA\",\"brand\":\"\"}");
        assertThat(patched.status()).as(patched.body()).isEqualTo(200);
        assertThat(patched.json().get("category").asString()).isEqualTo("PAPELERIA");
        assertThat(patched.json().get("brand").isNull()).as("marca vacia se borra").isTrue();
        assertThat(admin.queryForObject("SELECT metadata->>'changed_fields' FROM audit_log WHERE entity_id = ?::uuid "
                + "AND action = 'PRODUCT_UPDATED'", String.class, id)).contains("category", "brand");

        assertThat(owner.postJson(BASE, product(sku(), "X", "INVENTADA", null)).status()).isEqualTo(400);
        assertThat(owner.postJson(BASE, product(sku(), "X", "ARTE", "m".repeat(81))).status()).isEqualTo(400);
        assertThat(owner.patchJson(BASE + "/" + id, "{\"category\":\"otros\"}").status()).isEqualTo(400);
    }

    @Test
    void searchMatchesNameOrSkuCaseInsensitiveAndTreatsWildcardsLiterally() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        owner.postJson(BASE, product("LAP-001", "Lápiz negro HB", "ESCRITURA", null));
        owner.postJson(BASE, product("CUA-100", "Cuaderno 100% reciclado", "CUADERNOS", null));
        owner.postJson(BASE, product("CUA_200", "Cuaderno tapa dura", "CUADERNOS", null));
        owner.postJson(BASE, product("ART-001", "Témperas", "ARTE", null));

        assertThat(names(owner.get(BASE + "?q=cuaderno").json()))
                .containsExactly("Cuaderno 100% reciclado", "Cuaderno tapa dura");
        assertThat(names(owner.get(BASE + "?q=lap-0").json())).as("por SKU").containsExactly("Lápiz negro HB");
        assertThat(names(owner.get(BASE + "?q=100%25").json())).as("%% literal").containsExactly("Cuaderno 100% reciclado");
        assertThat(names(owner.get(BASE + "?q=%25").json())).containsExactly("Cuaderno 100% reciclado");
        assertThat(names(owner.get(BASE + "?q=CUA_").json())).as("_ literal").containsExactly("Cuaderno tapa dura");
        assertThat(names(owner.get(BASE + "?category=CUADERNOS").json())).hasSize(2);
        assertThat(names(owner.get(BASE + "?category=CUADERNOS&q=dura").json())).containsExactly("Cuaderno tapa dura");
        assertThat(owner.get(BASE + "?q=dura").json().get("totalElements").asInt()).isEqualTo(1);
        assertThat(names(owner.get(BASE + "?q=%20%20").json())).as("solo espacios = sin filtro").hasSize(4);

        assertThat(owner.get(BASE + "?category=NADA").status()).isEqualTo(400);
        assertThat(owner.get(BASE + "?q=" + "x".repeat(101)).status()).isEqualTo(400);
        assertThat(owner.get(BASE + "?q=a%00b").status()).isEqualTo(400);
    }

    @Test
    void searchNeverCrossesTenants() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        loggedIn(a.owner().email()).postJson(BASE, product(sku(), "Producto secreto de A", "ARTE", "Marca A"));

        ApiClient staffB = loggedIn(b.staff().email());
        assertThat(staffB.get(BASE + "?q=secreto").json().get("totalElements").asInt()).isZero();
        assertThat(staffB.get(BASE + "?category=ARTE").json().get("totalElements").asInt()).isZero();
    }
}
