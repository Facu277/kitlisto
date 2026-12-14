package com.kitlisto;

import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Ciclo de vida de ofertas (Fase 4b): publicar y congelar, pausar, archivar, stock, vencimiento y pausa automatica. */
class OfferLifecycleIT extends AbstractOfferIT {

    /** Oferta completa (revision 2): articulos 1 (Cuaderno A x2) y 3 (Lapiz x1), sucursal, precio y pago en local. */
    private String readyOffer(Fixture f) {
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

    private static ApiClient.Response publish(ApiClient api, String id, int revision) {
        return api.postJson(OFFERS + "/" + id + "/publish", "{\"revision\":" + revision + "}");
    }

    private static ApiClient.Response stock(ApiClient api, String id, int expected, int value) {
        return api.patchJson(OFFERS + "/" + id + "/stock",
                "{\"expectedAvailableKits\":" + expected + ",\"availableKits\":" + value + "}");
    }

    private static ApiClient.Response action(ApiClient api, String id, String action) {
        return api.send("POST", OFFERS + "/" + id + "/" + action, null, true);
    }

    private static String status(JsonNode detail) {
        return detail.get("offer").get("status").asString();
    }

    private static int revision(JsonNode detail) {
        return detail.get("offer").get("revision").asInt();
    }

    private int auditCount(String id, String action) {
        return admin.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id = ?::uuid AND action = ?",
                Integer.class, id, action);
    }

    @Test
    void publishFreezesTheKitAndStockMovesBetweenPublishedAndOutOfStock() {
        Fixture f = fixture();
        String id = readyOffer(f);
        ApiClient.Response published = publish(f.owner(), id, 2);
        assertThat(published.status()).as(published.body()).isEqualTo(200);
        assertThat(status(published.json())).as("sin stock al publicar").isEqualTo("OUT_OF_STOCK");
        assertThat(published.json().get("frozen").asBoolean()).isTrue();
        assertThat(published.json().get("offer").get("publishedAt").isNull()).isFalse();
        assertThat(published.json().get("suggestedPrice").asString()).isEqualTo("2300.00");

        // El catalogo cambia: la oferta publicada conserva la copia.
        admin.update("UPDATE product SET price = 9999, name = 'Renombrado' WHERE id = ?", f.cuaderno());
        JsonNode frozen = f.owner().get(OFFERS + "/" + id).json();
        assertThat(frozen.get("suggestedPrice").asString()).isEqualTo("2300.00");
        assertThat(frozen.get("items").get(0).get("product").get("name").asString()).isEqualTo("Cuaderno A");
        assertThat(frozen.get("items").get(0).get("product").get("price").asString()).isEqualTo("1000.00");

        ApiClient.Response withStock = stock(f.owner(), id, 0, 5);
        assertThat(withStock.status()).as(withStock.body()).isEqualTo(200);
        assertThat(status(withStock.json())).isEqualTo("PUBLISHED");
        assertThat(withStock.json().get("offer").get("availableKits").asInt()).isEqualTo(5);
        assertThat(revision(withStock.json())).as("el stock no cambia la revision").isEqualTo(revision(published.json()));
        ApiClient.Response stale = stock(f.owner(), id, 0, 7);
        assertThat(stale.status()).isEqualTo(409);
        assertThat(code(stale)).isEqualTo("STOCK_CHANGED");
        assertThat(status(stock(f.owner(), id, 5, 0).json())).isEqualTo("OUT_OF_STOCK");
        assertThat(stock(f.owner(), id, 0, -1).status()).isEqualTo(400);
        assertThat(stock(f.owner(), id, 0, 100_001).status()).isEqualTo(400);
        assertThat(admin.queryForObject("SELECT metadata::text FROM audit_log WHERE entity_id = ?::uuid "
                + "AND action = 'OFFER_STOCK_ADJUSTED' ORDER BY created_at, id LIMIT 1", String.class, id))
                .contains("\"previous\": 0").contains("\"current\": 5");
        assertThat(auditCount(id, "OFFER_STOCK_ADJUSTED")).isEqualTo(2);

        // Publicada: el kit y los datos comerciales no se editan.
        int rev = revision(f.owner().get(OFFERS + "/" + id).json());
        assertThat(code(f.owner().putJson(OFFERS + "/" + id + "/items", items(rev)))).isEqualTo("OFFER_NOT_EDITABLE");
        assertThat(code(f.owner().putJson(OFFERS + "/" + id, settings(rev, "\"1.00\"", null, "null", "null"))))
                .isEqualTo("OFFER_NOT_EDITABLE");
        assertThat(code(publish(f.owner(), id, rev))).isEqualTo("INVALID_OFFER_TRANSITION");
        assertThat(auditCount(id, "OFFER_PUBLISHED")).isEqualTo(1);
    }

    @Test
    void incompleteOrStaleOffersAreNotPublished() {
        Fixture f = fixture();
        String empty = create(f.owner(), f.versionId(), false).json().get("offer").get("id").asString();
        ApiClient.Response notReady = publish(f.owner(), empty, 0);
        assertThat(notReady.status()).isEqualTo(409);
        assertThat(code(notReady)).isEqualTo("OFFER_NOT_READY");
        List<String> missing = new ArrayList<>();
        notReady.json().get("missing").forEach(m -> missing.add(m.asString()));
        assertThat(missing).contains("NO_ITEMS", "PRICE_MISSING", "STORE_MISSING");
        assertThat(status(f.owner().get(OFFERS + "/" + empty).json())).isEqualTo("DRAFT");

        String ready = readyOffer(f);
        assertThat(code(publish(f.owner(), ready, 1))).isEqualTo("REVISION_CONFLICT");
        // Un producto archivado despues de armar el kit impide publicar.
        admin.update("UPDATE product SET status = 'ARCHIVED' WHERE id = ?", f.lapiz());
        ApiClient.Response archivedProduct = publish(f.owner(), ready, 2);
        assertThat(code(archivedProduct)).isEqualTo("OFFER_NOT_READY");
        assertThat(archivedProduct.json().get("missing").toString()).contains("PRODUCT_UNAVAILABLE");
    }

    @Test
    void pauseThenEditThenRepublish() {
        Fixture f = fixture();
        String id = readyOffer(f);
        stock(f.owner(), id, 0, 3);
        assertThat(status(publish(f.owner(), id, 2).json())).isEqualTo("PUBLISHED");

        ApiClient.Response paused = action(f.owner(), id, "pause");
        assertThat(paused.status()).as(paused.body()).isEqualTo(200);
        assertThat(status(paused.json())).isEqualTo("PAUSED");
        assertThat(paused.json().get("offer").get("pausedReason").asString()).isEqualTo("MANUAL");
        assertThat(paused.json().get("frozen").asBoolean()).as("pausada se ve con el catalogo actual").isFalse();
        assertThat(code(action(f.owner(), id, "pause"))).isEqualTo("INVALID_OFFER_TRANSITION");

        int rev = revision(paused.json());
        ApiClient.Response edited = f.owner().putJson(OFFERS + "/" + id + "/items",
                items(rev, line(1, f.cuadernoAlt(), 2), line(3, f.lapiz(), 1)));
        assertThat(edited.status()).as(edited.body()).isEqualTo(200);
        assertThat(status(edited.json())).isEqualTo("PAUSED");
        admin.update("UPDATE product SET price = 1500 WHERE id = ?", f.cuadernoAlt());

        ApiClient.Response republished = publish(f.owner(), id, revision(edited.json()));
        assertThat(republished.status()).as(republished.body()).isEqualTo(200);
        assertThat(status(republished.json())).isEqualTo("PUBLISHED");
        assertThat(republished.json().get("offer").get("pausedReason").isNull()).isTrue();
        assertThat(republished.json().get("suggestedPrice").asString()).isEqualTo("3300.00");
        admin.update("UPDATE product SET price = 1 WHERE id = ?", f.cuadernoAlt());
        assertThat(f.owner().get(OFFERS + "/" + id).json().get("suggestedPrice").asString()).isEqualTo("3300.00");
        assertThat(auditCount(id, "OFFER_PAUSED")).isEqualTo(1);
        assertThat(auditCount(id, "OFFER_PUBLISHED")).isEqualTo(2);
    }

    @Test
    void archivingIsFinal() {
        Fixture f = fixture();
        String id = readyOffer(f);
        publish(f.owner(), id, 2);
        ApiClient.Response archived = action(f.owner(), id, "archive");
        assertThat(archived.status()).as(archived.body()).isEqualTo(200);
        assertThat(status(archived.json())).isEqualTo("ARCHIVED");
        assertThat(archived.json().get("frozen").asBoolean()).isTrue();
        int rev = revision(archived.json());
        assertThat(code(action(f.owner(), id, "archive"))).isEqualTo("INVALID_OFFER_TRANSITION");
        assertThat(code(action(f.owner(), id, "pause"))).isEqualTo("INVALID_OFFER_TRANSITION");
        assertThat(code(publish(f.owner(), id, rev))).isEqualTo("INVALID_OFFER_TRANSITION");
        assertThat(code(stock(f.owner(), id, 0, 1))).isEqualTo("INVALID_OFFER_TRANSITION");
        assertThat(code(f.owner().putJson(OFFERS + "/" + id + "/items", items(rev)))).isEqualTo("OFFER_NOT_EDITABLE");

        String draft = create(f.owner(), f.versionId(), false).json().get("offer").get("id").asString();
        assertThat(status(action(f.owner(), draft, "archive").json())).as("un borrador tambien se archiva")
                .isEqualTo("ARCHIVED");
        assertThat(auditCount(id, "OFFER_ARCHIVED")).isEqualTo(1);
    }

    @Test
    void publishedOffersPauseThemselvesWhenTheListChangesOrDisappears() {
        Fixture f = fixture();
        String id = readyOffer(f);
        stock(f.owner(), id, 0, 4);
        publish(f.owner(), id, 2);

        UUID v2 = UUID.randomUUID();
        admin.update("UPDATE school_list_version SET status = 'SUPERSEDED' WHERE id = ?", f.versionId());
        admin.update("INSERT INTO school_list_version (id, tenant_id, list_id, version_number, data_origin) "
                + "VALUES (?, ?, ?, 2, 'synthetic')", v2, f.institution().tenantId(), f.listId());
        addItem(f.institution().tenantId(), v2, 1, "CUADERNOS", "Cuaderno v2", true);
        admin.update("UPDATE school_list_version SET status = 'PUBLISHED', published_at = now() WHERE id = ?", v2);

        // La lista de ofertas reconcilia antes de filtrar.
        JsonNode pausedList = f.owner().get(OFFERS + "?status=PAUSED").json();
        assertThat(pausedList.get("totalElements").asInt()).isEqualTo(1);
        JsonNode paused = f.owner().get(OFFERS + "/" + id).json();
        assertThat(status(paused)).isEqualTo("PAUSED");
        assertThat(paused.get("offer").get("pausedReason").asString()).isEqualTo("LIST_CHANGED");
        assertThat(admin.queryForObject("SELECT actor_type || ' ' || (actor_user_id IS NULL) FROM audit_log "
                + "WHERE entity_id = ?::uuid AND action = 'OFFER_AUTO_PAUSED'", String.class, id)).isEqualTo("SYSTEM true");
        ApiClient.Response republish = publish(f.owner(), id, revision(paused));
        assertThat(code(republish)).isEqualTo("OFFER_NOT_READY");
        assertThat(republish.json().get("missing").toString()).contains("LIST_NOT_CURRENT");
        assertThat(auditCount(id, "OFFER_AUTO_PAUSED")).as("se reconcilia una sola vez").isEqualTo(1);
    }

    @Test
    void publishedOffersPauseWhenTheInstitutionIsSuspended() {
        Fixture f = fixture();
        String id = readyOffer(f);
        stock(f.owner(), id, 0, 4);
        publish(f.owner(), id, 2);
        admin.update("UPDATE tenant SET status = 'SUSPENDED' WHERE id = ?", f.institution().tenantId());

        // Cualquier accion reconcilia primero: el stock se ajusta y la oferta queda pausada.
        ApiClient.Response adjusted = stock(f.owner(), id, 4, 6);
        assertThat(adjusted.status()).as(adjusted.body()).isEqualTo(200);
        assertThat(status(adjusted.json())).isEqualTo("PAUSED");
        assertThat(adjusted.json().get("offer").get("pausedReason").asString()).isEqualTo("LIST_UNAVAILABLE");
        assertThat(adjusted.json().get("frozen").asBoolean()).isFalse();
    }

    @Test
    void expiredOffersAreReactivatedByExtendingTheEndDate() {
        Fixture f = fixture();
        String id = readyOffer(f);
        stock(f.owner(), id, 0, 2);
        publish(f.owner(), id, 2);
        admin.update("UPDATE offer SET valid_from = NULL, valid_until = current_date - 3 WHERE id = ?::uuid", id);

        JsonNode expired = f.owner().get(OFFERS + "/" + id).json();
        assertThat(status(expired)).isEqualTo("EXPIRED");
        assertThat(auditCount(id, "OFFER_EXPIRED")).isEqualTo(1);
        ApiClient.Response restocked = stock(f.owner(), id, 2, 3);
        assertThat(restocked.status()).as("el stock se ajusta igual").isEqualTo(200);
        assertThat(status(restocked.json())).isEqualTo("EXPIRED");

        ApiClient.Response extended = f.owner().patchJson(OFFERS + "/" + id + "/validity", "{\"validUntil\":\"2099-12-31\"}");
        assertThat(extended.status()).as(extended.body()).isEqualTo(200);
        assertThat(status(extended.json())).isEqualTo("PUBLISHED");
        assertThat(extended.json().get("offer").get("validUntil").asString()).isEqualTo("2099-12-31");
        assertThat(auditCount(id, "OFFER_VALIDITY_UPDATED")).isEqualTo(1);

        String draft = create(f.owner(), f.versionId(), false).json().get("offer").get("id").asString();
        assertThat(code(f.owner().patchJson(OFFERS + "/" + draft + "/validity", "{\"validUntil\":\"2099-12-31\"}")))
                .isEqualTo("INVALID_OFFER_TRANSITION");
        assertThat(f.owner().patchJson(OFFERS + "/" + id + "/validity", "{}").status()).isEqualTo(400);
    }

    @Test
    void concurrentStockAdjustmentsDoNotOverwriteEachOther() throws Exception {
        Fixture f = fixture();
        String id = readyOffer(f);
        List<ApiClient> clients = List.of(loggedIn(f.store().owner().email()), loggedIn(f.store().owner().email()),
                loggedIn(f.store().owner().email()));
        ExecutorService pool = Executors.newFixedThreadPool(clients.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        int value = 10;
        for (ApiClient client : clients) {
            int target = value++;
            futures.add(pool.submit(() -> {
                go.await();
                return stock(client, id, 0, target).status();
            }));
        }
        go.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : futures) {
            statuses.add(future.get(30, TimeUnit.SECONDS));
        }
        pool.shutdown();
        assertThat(statuses).containsOnly(200, 409);
        assertThat(statuses.stream().filter(s -> s == 200).count()).isEqualTo(1);
        assertThat(auditCount(id, "OFFER_STOCK_ADJUSTED")).isEqualTo(1);
    }

    @Test
    void onlyTheOwnerChangesTheLifecycleAndOtherTenantsSeeNothing() {
        Fixture f = fixture();
        String id = readyOffer(f);
        ApiClient staff = loggedIn(f.store().staff().email());
        assertThat(publish(staff, id, 2).status()).isEqualTo(403);
        assertThat(action(staff, id, "pause").status()).isEqualTo(403);
        assertThat(action(staff, id, "archive").status()).isEqualTo(403);
        assertThat(stock(staff, id, 0, 1).status()).isEqualTo(403);
        assertThat(staff.patchJson(OFFERS + "/" + id + "/validity", "{\"validUntil\":\"2099-12-31\"}").status())
                .isEqualTo(403);

        TestData.Bookstore other = data.createBookstore();
        ApiClient ownerB = loggedIn(other.owner().email());
        assertThat(publish(ownerB, id, 2).status()).isEqualTo(404);
        assertThat(action(ownerB, id, "archive").status()).isEqualTo(404);
        assertThat(stock(ownerB, id, 0, 1).status()).isEqualTo(404);
        assertThat(status(f.owner().get(OFFERS + "/" + id).json())).isEqualTo("DRAFT");
    }
}
