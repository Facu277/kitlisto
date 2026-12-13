package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Barrido de errores: ninguna respuesta (4xx) debe contener trazas, SQL, nombres de clases/constraints, versiones de
 * servidor ni HTML por defecto, y entradas hostiles (NUL, JSON anidado, numeros gigantes...) nunca deben terminar en 5xx.
 */
class ErrorResponsesIT extends AbstractApiIT {

    private static final String BASE = "/api/v1/bookstore/catalog/products";

    private static final List<String> LEAK_FRAGMENTS = List.of(
            "Exception", "at com.", "at org.", "at java.", "stackTrace", "\"trace\"", "SELECT ", "INSERT ", "UPDATE ",
            "DELETE FROM", "psql", "Postgre", "postgres", "kitlisto_app", "kitlisto_migrator", "jdbc:", "SQLState",
            "Hibernate", "org.springframework", "jakarta.", "tools.jackson", "com.fasterxml", "java.lang", "Tomcat",
            "Apache", "<html", "Whitelabel", "product_tenant_sku_uk", "ERROR:", "Detail:", "\"exception\"", "\"message\"",
            "\"path\"", "\"error\"");

    /** Rechazos del propio Tomcat (antes de Spring): ver containerLevelRejectionsReturnProblemDetails. */
    private static final Set<String> CONTAINER_LEVEL = Set.of("%00 en ruta", "%ff en ruta", "..%2f en ruta", "%2f en ruta");

    private static final Set<String> PROBLEM_FIELDS = Set.of("type", "title", "status", "detail", "instance", "requestId", "errors", "code");

    private static String create(String sku, String name, String price) {
        return "{\"sku\":\"" + sku + "\",\"name\":\"" + name + "\",\"price\":" + price + "}";
    }

    private static String sku() {
        return "ERR-" + UUID.randomUUID().toString().substring(0, 8);
    }

    @Test
    void errorResponsesNeverLeakInternalsAndHostileInputNeverCausesA5xx() {
        TestData.Bookstore store = data.createBookstore();
        UUID existing = data.createProduct(store.tenantId(), sku(), "Existente");
        ApiClient owner = loggedIn(store.owner().email());
        ApiClient anonymous = client();
        anonymous.fetchCsrf();
        String duplicateSku = sku();
        owner.postJson(BASE, create(duplicateSku, "Base", "1"));
        String deepJson = "{\"a\":".repeat(3000) + "1" + "}".repeat(3000);
        String hugeDescription = "x".repeat(1_500_000);

        Map<String, ApiClient.Response> responses = new LinkedHashMap<>();
        // 400 de validacion y de formato
        responses.put("JSON roto", owner.postJson(BASE, "{no es json"));
        responses.put("JSON vacio", owner.postJson(BASE, ""));
        responses.put("JSON array", owner.postJson(BASE, "[1,2,3]"));
        responses.put("null", owner.postJson(BASE, "null"));
        responses.put("tipo erroneo", owner.postJson(BASE, "{\"sku\":123,\"name\":true,\"price\":\"abc\"}"));
        responses.put("precio NaN", owner.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"X\",\"price\":NaN}"));
        responses.put("precio negativo", owner.postJson(BASE, create(sku(), "X", "-1")));
        responses.put("precio 3 decimales", owner.postJson(BASE, create(sku(), "X", "1.001")));
        responses.put("precio 13 digitos", owner.postJson(BASE, create(sku(), "X", "1000000000000.00")));
        responses.put("precio 1e999999999", owner.postJson(BASE, create(sku(), "X", "1e999999999")));
        responses.put("precio -1e999999999", owner.postJson(BASE, create(sku(), "X", "-1e999999999")));
        responses.put("precio 1e-999999999", owner.postJson(BASE, create(sku(), "X", "1e-999999999")));
        responses.put("precio con 2000 digitos", owner.postJson(BASE, create(sku(), "X", "9".repeat(2000))));
        responses.put("sku invalido", owner.postJson(BASE, create("sku con espacios", "X", "1")));
        responses.put("sku 10k", owner.postJson(BASE, create("A".repeat(10_000), "X", "1")));
        responses.put("nombre 10k", owner.postJson(BASE, create(sku(), "n".repeat(10_000), "1")));
        responses.put("descripcion 1.5MB", owner.postJson(BASE,
                "{\"sku\":\"" + sku() + "\",\"name\":\"X\",\"price\":1,\"description\":\"" + hugeDescription + "\"}"));
        responses.put("JSON anidado 3000", owner.postJson(BASE, deepJson));
        responses.put("campo duplicado", owner.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"sku\":\"" + sku() + "\",\"name\":\"X\",\"price\":1}"));
        responses.put("propiedad desconocida", owner.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"X\",\"price\":1,\"x\":1}"));
        responses.put("PATCH vacio", owner.patchJson(BASE + "/" + existing, "{}"));
        responses.put("PATCH nombre vacio", owner.patchJson(BASE + "/" + existing, "{\"name\":\"\"}"));
        responses.put("PATCH nulo", owner.patchJson(BASE + "/" + existing, "{\"name\":null,\"price\":null,\"description\":null}"));
        // 400 de parametros
        responses.put("uuid invalido", owner.get(BASE + "/no-es-uuid"));
        responses.put("page=abc", owner.get(BASE + "?page=abc"));
        responses.put("page desbordado", owner.get(BASE + "?page=99999999999999999999"));
        responses.put("page enorme", owner.get(BASE + "?page=2147483647&size=100"));
        responses.put("size=0", owner.get(BASE + "?size=0"));
        responses.put("size=1e2", owner.get(BASE + "?size=1e2"));
        responses.put("status vacio", owner.get(BASE + "?status="));
        responses.put("status invalido", owner.get(BASE + "?status=DELETED"));
        responses.put("parametros repetidos", owner.get(BASE + "?size=5&size=500&page=1&page=-1"));
        // 401 / 403 / 404 / 405 / 406 / 409 / 415
        responses.put("anonimo GET", anonymous.get(BASE));
        responses.put("anonimo POST", anonymous.postJson(BASE, create(sku(), "X", "1")));
        responses.put("sin CSRF", owner.send("POST", BASE, create(sku(), "X", "1"), false));
        responses.put("ruta inexistente", owner.get("/api/v1/no-existe"));
        responses.put("ruta fuera de /api", owner.get("/cualquier-cosa"));
        responses.put("recurso inexistente", owner.get(BASE + "/" + UUID.randomUUID()));
        responses.put("PUT coleccion", owner.send("PUT", BASE, "{}", true));
        responses.put("DELETE coleccion", owner.delete(BASE));
        responses.put("POST detalle", owner.postJson(BASE + "/" + existing, "{}"));
        responses.put("OPTIONS", owner.send("OPTIONS", BASE, null, false));
        responses.put("Accept xml", owner.get(BASE, "Accept", "application/xml"));
        responses.put("Accept html", owner.get(BASE, "Accept", "text/html"));
        responses.put("Content-Type xml", owner.postRaw(BASE, "application/xml", "<a/>"));
        responses.put("Content-Type invalido", owner.postRaw(BASE, "esto/no/es/un/tipo", "{}"));
        responses.put("SKU duplicado", owner.postJson(BASE, create(duplicateSku, "Otro", "2")));
        // rutas con codificacion hostil (rechazadas por el firewall o el contenedor)
        responses.put("%00 en ruta", owner.get(BASE + "/%00"));
        responses.put("%ff en ruta", owner.get(BASE + "/%ff"));
        responses.put("..%2f en ruta", owner.get(BASE + "/..%2fauth/me"));
        responses.put("%2f en ruta", owner.get("/api/v1/bookstore%2fcatalog/products"));
        responses.put(";param en ruta", owner.get(BASE + ";jsessionid=abc"));
        responses.put("doble barra", owner.get("/api//v1/bookstore/catalog/products"));
        // caracteres hostiles que si caben en una URL valida
        responses.put("query con comillas SQL", owner.get(BASE + "?status=%27%3B%20DROP%20TABLE%20product%3B--"));
        responses.put("path con comillas SQL", owner.get(BASE + "/%27%20OR%201%3D1--"));
        // Sustitutos aislados y emojis en JSON (los NUL tienen su propia prueba)
        responses.put("sustituto aislado", owner.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"a\\ud800b\",\"price\":1}"));
        responses.put("emoji", owner.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"Cuaderno \\ud83d\\ude00\",\"price\":1}"));

        List<String> serverErrors = new ArrayList<>();
        List<String> leaks = new ArrayList<>();
        List<String> notProblem = new ArrayList<>();
        List<String> unexpectedFields = new ArrayList<>();
        List<String> serverHeaders = new ArrayList<>();
        responses.forEach((name, response) -> {
            if (response.status() >= 500) {
                serverErrors.add(name + " -> " + response.status());
            }
            if (response.header("Server").isPresent() || response.header("X-Powered-By").isPresent()) {
                serverHeaders.add(name + " -> " + response.header("Server").orElse("") + response.header("X-Powered-By").orElse(""));
            }
            if (response.status() < 400 || response.body().isBlank() || CONTAINER_LEVEL.contains(name)) {
                return;
            }
            for (String fragment : LEAK_FRAGMENTS) {
                if (response.body().contains(fragment)) {
                    leaks.add(name + " (" + response.status() + ") contiene '" + fragment + "': "
                            + response.body().substring(0, Math.min(400, response.body().length())).replace('\n', ' '));
                }
            }
            if (!response.header("Content-Type").map(v -> v.startsWith("application/problem+json")).orElse(false)) {
                notProblem.add(name + " (" + response.status() + ") " + response.header("Content-Type").orElse("sin Content-Type"));
                return;
            }
            JsonNode json = response.json();
            json.propertyNames().forEach(field -> {
                if (!PROBLEM_FIELDS.contains(field)) {
                    unexpectedFields.add(name + " -> campo " + field);
                }
            });
        });

        assertThat(serverErrors).as("entradas hostiles que provocaron 5xx").isEmpty();
        assertThat(leaks).as("filtraciones de detalles internos").isEmpty();
        assertThat(notProblem).as("errores con cuerpo que no son application/problem+json").isEmpty();
        assertThat(unexpectedFields).as("campos inesperados en Problem Details").isEmpty();
        assertThat(serverHeaders).as("cabeceras que revelan el servidor").isEmpty();

        // Las entradas hostiles no dejaron basura ni cambiaron lo existente.
        assertThat(admin.queryForObject("SELECT name FROM product WHERE id = ?", String.class, existing)).isEqualTo("Existente");
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE tenant_id = ? AND name LIKE '%' || chr(1) || '%'",
                Integer.class, store.tenantId())).isZero();
    }

    /**
     * Un caracter NUL (U+0000) en un texto no se puede guardar en PostgreSQL (text/varchar lo rechazan). Debe tratarse como
     * entrada invalida (400), nunca como un 500 que ademas llena el log con un stack trace por cada solicitud.
     */
    /**
     * Contrato: las rutas con codificacion invalida o prohibida (%00, %ff, %2f) las rechaza Tomcat
     * con su pagina HTML por defecto (400, text/html); ProblemErrorReportValve debe responder Problem Details para no romper
     * el contrato "todo error es application/problem+json". (corregido: prueba habilitada).
     */
    @Test
    void containerLevelRejectionsReturnProblemDetailsInsteadOfTomcatHtml() {
        ApiClient owner = loggedIn(data.createBookstore().owner().email());

        for (String path : List.of(BASE + "/%00", BASE + "/%ff", BASE + "/..%2fauth/me", "/api/v1/bookstore%2fcatalog/products")) {
            ApiClient.Response response = owner.get(path);
            assertThat(response.status()).as(path).isEqualTo(400);
            assertThat(response.header("Content-Type")).as(path).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
            assertThat(response.body()).as(path).doesNotContain("<html");
        }
    }

    @Test
    void nulCharacterInTextFieldsIsRejectedWith400NotA500() {
        TestData.Bookstore store = data.createBookstore();
        UUID existing = data.createProduct(store.tenantId(), sku(), "Existente");
        ApiClient owner = loggedIn(store.owner().email());

        Map<String, ApiClient.Response> responses = new LinkedHashMap<>();
        responses.put("NUL en nombre", owner.postJson(BASE, "{\"sku\":\"" + sku() + "\",\"name\":\"a\\u0000b\",\"price\":1}"));
        responses.put("NUL en descripcion", owner.postJson(BASE,
                "{\"sku\":\"" + sku() + "\",\"name\":\"X\",\"description\":\"a\\u0000b\",\"price\":1}"));
        responses.put("NUL en PATCH nombre", owner.patchJson(BASE + "/" + existing, "{\"name\":\"a\\u0000b\"}"));
        responses.put("NUL en PATCH descripcion", owner.patchJson(BASE + "/" + existing, "{\"description\":\"a\\u0000b\"}"));

        responses.forEach((name, response) -> assertThat(response.status()).as(name).isEqualTo(400));
        assertThat(admin.queryForObject("SELECT name FROM product WHERE id = ?", String.class, existing)).isEqualTo("Existente");
    }

    @Test
    void validationErrorsListFieldsAndConstraintsButNeverTheSubmittedValues() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        String canary = "VALOR-SENSIBLE-" + UUID.randomUUID();

        ApiClient.Response response = owner.postJson(BASE,
                "{\"sku\":\"" + canary + " con espacios\",\"name\":\"\",\"description\":\"" + "d".repeat(2001) + "\",\"price\":-3.1415}");

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.body()).doesNotContain(canary).doesNotContain("3.1415").doesNotContain("ddddd");
        List<String> fields = new ArrayList<>();
        response.json().get("errors").forEach(e -> fields.add(e.get("field").asString()));
        assertThat(fields).contains("sku", "name", "description", "price");
    }
}
