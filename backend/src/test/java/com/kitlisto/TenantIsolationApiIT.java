package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Aislamiento entre librerias a traves de la API: acceso por URL a recursos ajenos, tenant impuesto por el cliente,
 * CSRF y roles en cada verbo, y escrituras concurrentes. Complementa CatalogIT.
 */
class TenantIsolationApiIT extends AbstractApiIT {

    private static final String BASE = "/api/v1/bookstore/catalog/products";

    private static String sku() {
        return "ISO-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String productJson(String sku) {
        return "{\"sku\":\"" + sku + "\",\"name\":\"Producto ficticio\",\"price\":10}";
    }

    private String snapshot(UUID productId) {
        return admin.queryForObject("SELECT to_jsonb(p)::text FROM product p WHERE id = ?", String.class, productId);
    }

    private int auditRowsOf(UUID entityId) {
        return admin.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id = ?", Integer.class, entityId);
    }

    /** Cuerpo sin los campos que dependen de la URL pedida (instance) o de la solicitud (requestId). */
    private static JsonNode comparable(ApiClient.Response response) {
        JsonNode json = response.json();
        if (json instanceof ObjectNode node) {
            node.remove("instance");
            node.remove("requestId");
        }
        return json;
    }

    // ------------------------------------------------------------------ 1. acceso cruzado por URL

    @Test
    void foreignProductGetPatchDeleteAreUniform404AndTheRowIsUntouched() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        UUID productOfB = data.createProduct(b.tenantId(), sku(), "Solo de B");
        UUID productOfA = data.createProduct(a.tenantId(), sku(), "Solo de A");
        String snapshotB = snapshot(productOfB);
        String snapshotA = snapshot(productOfA);
        int auditB = auditRowsOf(productOfB);
        ApiClient ownerA = loggedIn(a.owner().email());
        ApiClient ownerB = loggedIn(b.owner().email());
        UUID ghost = UUID.randomUUID();
        String patch = "{\"name\":\"Hackeado\",\"description\":\"Hackeado\",\"price\":1}";

        Map<String, Function<UUID, ApiClient.Response>> operations = new LinkedHashMap<>();
        operations.put("GET", id -> ownerA.get(BASE + "/" + id));
        operations.put("PATCH", id -> ownerA.patchJson(BASE + "/" + id, patch));
        operations.put("DELETE", id -> ownerA.delete(BASE + "/" + id));

        operations.forEach((verb, call) -> {
            ApiClient.Response foreign = call.apply(productOfB);
            ApiClient.Response missing = call.apply(ghost);

            assertThat(foreign.status()).as("%s ajeno", verb).isEqualTo(404);
            assertThat(missing.status()).as("%s inexistente", verb).isEqualTo(404);
            assertThat((Object) comparable(foreign)).as("%s: cuerpo indistinguible de un recurso inexistente", verb)
                    .isEqualTo(comparable(missing));
            assertThat(foreign.header("Content-Type")).isEqualTo(missing.header("Content-Type"));
            assertThat(foreign.body()).as("no revela de quien es").doesNotContain(b.tenantId().toString())
                    .doesNotContain(b.slug()).doesNotContain("Solo de B");
        });

        // La fila del otro tenant no cambio en NINGUNA columna (ni updated_at), ni se audito nada sobre ella.
        assertThat(snapshot(productOfB)).isEqualTo(snapshotB);
        assertThat(auditRowsOf(productOfB)).isEqualTo(auditB);
        assertThat(snapshot(productOfA)).isEqualTo(snapshotA);

        // Y a la inversa: B tampoco alcanza lo de A.
        assertThat(ownerB.get(BASE + "/" + productOfA).status()).isEqualTo(404);
        assertThat(ownerB.patchJson(BASE + "/" + productOfA, patch).status()).isEqualTo(404);
        assertThat(ownerB.delete(BASE + "/" + productOfA).status()).isEqualTo(404);
        assertThat(snapshot(productOfA)).isEqualTo(snapshotA);

        // Listados: cada tenant ve solo lo suyo, aun pidiendo archivados.
        assertThat(ownerA.get(BASE + "?size=100").body()).contains("Solo de A").doesNotContain("Solo de B");
        assertThat(ownerA.get(BASE + "?size=100&status=ARCHIVED").json().get("totalElements").asInt()).isZero();
    }

    @Test
    void staffOfAnotherTenantGets404OnReadAnd403OnWritesAndTheRowIsUntouched() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        UUID productOfB = data.createProduct(b.tenantId(), sku(), "Solo de B");
        String snapshotB = snapshot(productOfB);
        ApiClient staffA = loggedIn(a.staff().email());

        assertThat(staffA.get(BASE + "/" + productOfB).status()).isEqualTo(404);
        assertThat(staffA.patchJson(BASE + "/" + productOfB, "{\"name\":\"X\"}").status()).isEqualTo(403);
        assertThat(staffA.delete(BASE + "/" + productOfB).status()).isEqualTo(403);
        assertThat(snapshot(productOfB)).isEqualTo(snapshotB);
    }

    @Test
    void sameSkuInTwoTenantsStaysIndependentOnUpdateAndArchive() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        String shared = sku();
        UUID productA = data.createProduct(a.tenantId(), shared, "Mismo SKU A");
        UUID productB = data.createProduct(b.tenantId(), shared, "Mismo SKU B");
        ApiClient ownerA = loggedIn(a.owner().email());

        assertThat(ownerA.patchJson(BASE + "/" + productA, "{\"name\":\"A editado\"}").status()).isEqualTo(200);
        assertThat(ownerA.delete(BASE + "/" + productA).status()).isEqualTo(204);

        assertThat(admin.queryForObject("SELECT name || '/' || status FROM product WHERE id = ?", String.class, productB))
                .isEqualTo("Mismo SKU B/ACTIVE");
    }

    // ------------------------------------------------------------------ 2. tenant impuesto por el cliente

    @Test
    void tenantIdentifiersInBodyQueryOrHeaderAreRejectedOnEveryVerbWithoutSideEffects() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        UUID productOfA = data.createProduct(a.tenantId(), sku(), "Original");
        UUID productOfB = data.createProduct(b.tenantId(), sku(), "Original B");
        String snapshotA = snapshot(productOfA);
        String snapshotB = snapshot(productOfB);
        ApiClient owner = loggedIn(a.owner().email());
        String foreign = b.tenantId().toString();
        String own = a.tenantId().toString();

        Map<String, ApiClient.Response> attempts = new LinkedHashMap<>();
        // cabecera
        attempts.put("POST + X-Tenant-Id ajeno", owner.postJson(BASE, productJson(sku()), "X-Tenant-Id", foreign));
        attempts.put("POST + X-Tenant-Id propio", owner.postJson(BASE, productJson(sku()), "X-Tenant-Id", own));
        attempts.put("PATCH + X-Tenant-Id", owner.patchJson(BASE + "/" + productOfA, "{\"name\":\"X\"}", "X-Tenant-Id", foreign));
        attempts.put("DELETE + X-Tenant-Id", owner.delete(BASE + "/" + productOfA, "X-Tenant-Id", own));
        attempts.put("GET detalle + X-Tenant-Id", owner.get(BASE + "/" + productOfA, "X-Tenant-Id", own));
        attempts.put("X-Tenant-Id vacio", owner.get(BASE, "X-Tenant-Id", ""));
        attempts.put("X-TENANT-ID mayusculas", owner.get(BASE, "X-TENANT-ID", foreign));
        // query
        for (String name : List.of("tenantId", "tenant_id", "TENANTID", "ownerId", "owner_id", "bookstoreId", "bookstore_id")) {
            attempts.put("GET ?" + name, owner.get(BASE + "?" + name + "=" + foreign));
            attempts.put("DELETE ?" + name, owner.delete(BASE + "/" + productOfA + "?" + name + "=" + foreign));
            attempts.put("PATCH ?" + name, owner.patchJson(BASE + "/" + productOfA + "?" + name + "=" + own, "{\"name\":\"X\"}"));
            attempts.put("POST ?" + name, owner.postJson(BASE + "?" + name + "=" + foreign, productJson(sku())));
        }
        attempts.put("nombre codificado %74enantId", owner.get(BASE + "?%74enantId=" + foreign));
        attempts.put("sin valor ?tenantId", owner.get(BASE + "?tenantId"));
        attempts.put("entre otros parametros", owner.get(BASE + "?page=0&size=5&tenantId=" + foreign + "&status=ACTIVE"));
        // cuerpo JSON
        for (String field : List.of("tenantId", "tenant_id", "ownerId", "owner_id", "bookstoreId", "bookstore_id", "TenantId")) {
            attempts.put("POST body " + field, owner.postJson(BASE,
                    "{\"sku\":\"" + sku() + "\",\"name\":\"X\",\"price\":1,\"" + field + "\":\"" + foreign + "\"}"));
            attempts.put("PATCH body " + field, owner.patchJson(BASE + "/" + productOfB,
                    "{\"name\":\"Hackeado\",\"" + field + "\":\"" + own + "\"}"));
        }
        attempts.put("POST body anidado", owner.postJson(BASE,
                "{\"sku\":\"" + sku() + "\",\"name\":\"X\",\"price\":1,\"tenant\":{\"id\":\"" + foreign + "\"}}"));
        attempts.put("POST body status/currency/id", owner.postJson(BASE,
                "{\"sku\":\"" + sku() + "\",\"name\":\"X\",\"price\":1,\"id\":\"" + UUID.randomUUID() + "\",\"status\":\"ARCHIVED\"}"));
        attempts.put("PATCH body sku/status", owner.patchJson(BASE + "/" + productOfA, "{\"sku\":\"NUEVO\",\"status\":\"ARCHIVED\"}"));
        // login tambien rechaza el tenant en query/cabecera
        ApiClient anonymous = client();
        anonymous.fetchCsrf();
        attempts.put("login + X-Tenant-Id", anonymous.postJson("/api/v1/auth/login",
                loginBody(a.owner().email(), TestData.PASSWORD), "X-Tenant-Id", foreign));
        attempts.put("login ?tenantId", anonymous.postJson("/api/v1/auth/login?tenantId=" + foreign,
                loginBody(a.owner().email(), TestData.PASSWORD)));

        List<String> notRejected = new ArrayList<>();
        attempts.forEach((name, response) -> {
            if (response.status() != 400) {
                notRejected.add(name + " -> " + response.status());
            }
        });
        assertThat(notRejected).as("solicitudes que debian ser 400").isEmpty();

        // Ningun efecto: ni en A ni en B; no se creo ningun producto ni se audito nada.
        assertThat(snapshot(productOfA)).isEqualTo(snapshotA);
        assertThat(snapshot(productOfB)).isEqualTo(snapshotB);
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE tenant_id IN (?, ?)", Integer.class,
                a.tenantId(), b.tenantId())).isEqualTo(2);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id IN (?, ?) AND action LIKE 'PRODUCT_%'",
                Integer.class, a.tenantId(), b.tenantId())).isZero();
    }

    @Test
    void tenantHeaderIsAlsoRejectedForAnonymousRequestsOnApiPaths() {
        ApiClient anonymous = client();
        anonymous.fetchCsrf();

        assertThat(anonymous.get("/api/v1/auth/me", "X-Tenant-Id", UUID.randomUUID().toString()).status()).isEqualTo(400);
        assertThat(anonymous.get(BASE + "?tenantId=" + UUID.randomUUID()).status()).isEqualTo(400);
        assertThat(anonymous.get("/actuator/health").status()).isEqualTo(200);
    }

    // ------------------------------------------------------------------ 6. roles, anonimo y CSRF

    @Test
    void staffIsForbiddenOnEveryWriteVerbAndTheDataDoesNotChange() {
        TestData.Bookstore store = data.createBookstore();
        UUID existing = data.createProduct(store.tenantId(), sku(), "Existente");
        String before = snapshot(existing);
        ApiClient staff = loggedIn(store.staff().email());

        assertThat(staff.postJson(BASE, productJson(sku())).status()).isEqualTo(403);
        assertThat(staff.patchJson(BASE + "/" + existing, "{\"name\":\"Cambio\"}").status()).isEqualTo(403);
        assertThat(staff.delete(BASE + "/" + existing).status()).isEqualTo(403);
        assertThat(staff.send("PUT", BASE + "/" + existing, "{\"name\":\"Cambio\"}", true).status()).isEqualTo(403);
        assertThat(staff.send("PUT", BASE, "{}", true).status()).isEqualTo(403);
        ApiClient.Response denied = staff.postJson(BASE, productJson(sku()));
        assertThat(denied.header("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
        assertThat(denied.body()).doesNotContain("BOOKSTORE_OWNER").doesNotContain("Exception");

        assertThat(snapshot(existing)).isEqualTo(before);
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE tenant_id = ?", Integer.class, store.tenantId()))
                .isEqualTo(1);
        assertThat(staff.get(BASE + "/" + existing).status()).as("sigue pudiendo leer").isEqualTo(200);
    }

    @Test
    void anonymousIsUnauthorizedOnEveryCatalogVerb() {
        TestData.Bookstore store = data.createBookstore();
        UUID existing = data.createProduct(store.tenantId(), sku(), "Existente");
        String before = snapshot(existing);
        ApiClient anonymous = client();
        anonymous.fetchCsrf(); // con CSRF valido, para llegar a la autorizacion

        assertThat(anonymous.get(BASE).status()).isEqualTo(401);
        assertThat(anonymous.get(BASE + "/" + existing).status()).isEqualTo(401);
        assertThat(anonymous.postJson(BASE, productJson(sku())).status()).isEqualTo(401);
        assertThat(anonymous.patchJson(BASE + "/" + existing, "{\"name\":\"X\"}").status()).isEqualTo(401);
        assertThat(anonymous.delete(BASE + "/" + existing).status()).isEqualTo(401);
        ApiClient.Response response = anonymous.get(BASE + "/" + existing);
        assertThat(response.header("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
        assertThat(response.header("WWW-Authenticate")).as("sin desafio Basic").isEmpty();
        assertThat(response.body()).doesNotContain("Existente");
        assertThat(snapshot(existing)).isEqualTo(before);

        // Sin CSRF las escrituras ni siquiera llegan a la autenticacion: 403.
        ApiClient bare = client();
        assertThat(bare.send("PATCH", BASE + "/" + existing, "{\"name\":\"X\"}", false).status()).isEqualTo(403);
        assertThat(bare.send("DELETE", BASE + "/" + existing, null, false).status()).isEqualTo(403);
    }

    @Test
    void authenticatedWritesWithoutOrWithWrongCsrfTokenAreForbiddenAndHaveNoEffect() {
        TestData.Bookstore store = data.createBookstore();
        UUID existing = data.createProduct(store.tenantId(), sku(), "Existente");
        String before = snapshot(existing);
        ApiClient owner = loggedIn(store.owner().email());
        String badToken = "token-falso-" + UUID.randomUUID();

        List<ApiClient.Response> forbidden = List.of(
                owner.send("POST", BASE, productJson(sku()), false),
                owner.send("PATCH", BASE + "/" + existing, "{\"name\":\"Hackeado\"}", false),
                owner.send("DELETE", BASE + "/" + existing, null, false),
                owner.send("POST", BASE, productJson(sku()), false, "X-XSRF-TOKEN", badToken),
                owner.send("PATCH", BASE + "/" + existing, "{\"name\":\"Hackeado\"}", false, "X-XSRF-TOKEN", badToken),
                owner.send("DELETE", BASE + "/" + existing, null, false, "X-XSRF-TOKEN", badToken),
                owner.send("POST", BASE, productJson(sku()), false, "X-XSRF-TOKEN", ""),
                owner.send("POST", "/api/v1/auth/logout", null, false, "X-XSRF-TOKEN", badToken));
        for (ApiClient.Response response : forbidden) {
            assertThat(response.status()).isEqualTo(403);
            assertThat(response.header("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
        }

        assertThat(snapshot(existing)).isEqualTo(before);
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE tenant_id = ?", Integer.class, store.tenantId()))
                .isEqualTo(1);
        assertThat(owner.get("/api/v1/auth/me").status()).as("la sesion sigue viva").isEqualTo(200);
        // Con el token correcto (cookie XSRF-TOKEN reflejada en la cabecera) si funciona.
        assertThat(owner.patchJson(BASE + "/" + existing, "{\"name\":\"Legitimo\"}").status()).isEqualTo(200);
    }

    @Test
    void csrfTokenOfAnotherSessionIsRejected() {
        TestData.Bookstore store = data.createBookstore();
        UUID existing = data.createProduct(store.tenantId(), sku(), "Existente");
        ApiClient victim = loggedIn(store.owner().email());
        ApiClient attacker = loggedIn(data.createBookstore().owner().email());
        // El atacante usa SU sesion con la cookie/cabecera de la victima: el token no coincide con su sesion/cookie.
        String victimToken = victim.cookie("XSRF-TOKEN");

        ApiClient.Response response = attacker.send("DELETE", BASE + "/" + existing, null, false,
                "X-XSRF-TOKEN", victimToken);

        assertThat(response.status()).isEqualTo(403);
        assertThat(admin.queryForObject("SELECT status FROM product WHERE id = ?", String.class, existing)).isEqualTo("ACTIVE");
    }

    // ------------------------------------------------------------------ concurrencia

    @Test
    void concurrentCreationOfTheSameSkuYieldsExactlyOneProductAndNeverA500() throws Exception {
        TestData.Bookstore store = data.createBookstore();
        String sku = sku();
        int threads = 8;
        List<ApiClient> clients = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            clients.add(loggedIn(store.owner().email()));
        }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (ApiClient client : clients) {
            futures.add(pool.submit(() -> {
                go.await();
                return client.postJson(BASE, productJson(sku)).status();
            }));
        }
        go.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : futures) {
            statuses.add(future.get(60, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        assertThat(statuses.stream().filter(s -> s == 201).count()).as("estados %s", statuses).isEqualTo(1);
        assertThat(statuses.stream().filter(s -> s == 409).count()).as("estados %s", statuses).isEqualTo(threads - 1);
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE tenant_id = ? AND sku = ?", Integer.class,
                store.tenantId(), sku)).isEqualTo(1);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id = ? AND action = 'PRODUCT_CREATED'",
                Integer.class, store.tenantId())).as("solo el alta ganadora se audita").isEqualTo(1);
    }

    @Test
    void concurrentUpdatesAndArchiveOfTheSameProductStayConsistent() throws Exception {
        TestData.Bookstore store = data.createBookstore();
        UUID id = data.createProduct(store.tenantId(), sku(), "Original");
        int threads = 6;
        List<ApiClient> clients = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            clients.add(loggedIn(store.owner().email()));
        }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            ApiClient client = clients.get(i);
            int n = i;
            futures.add(pool.submit(() -> {
                go.await();
                return n == 0 ? client.delete(BASE + "/" + id).status()
                        : client.patchJson(BASE + "/" + id, "{\"price\":" + (100 + n) + "}").status();
            }));
        }
        go.countDown();
        Set<Integer> statuses = new TreeSet<>();
        for (Future<Integer> future : futures) {
            statuses.add(future.get(60, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        assertThat(statuses).as("solo 200/204/409 (editar tras archivar), jamas 5xx").isSubsetOf(200, 204, 409);
        assertThat(admin.queryForObject("SELECT status FROM product WHERE id = ?", String.class, id)).isEqualTo("ARCHIVED");
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id = ? AND action = 'PRODUCT_ARCHIVED'",
                Integer.class, id)).isEqualTo(1);
    }
}
