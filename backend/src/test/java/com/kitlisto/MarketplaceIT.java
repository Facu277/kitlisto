package com.kitlisto;

import com.kitlisto.testsupport.ApiClient;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Portal publico (Fase 4c): visibilidad, datos expuestos, filtros, comparacion y acceso anonimo. */
class MarketplaceIT extends AbstractOfferIT {

    private static final String MARKET = "/api/v1/marketplace";

    /** Oferta publicada y visible hoy (vigencia sin inicio y fin lejano), con {@code kits} disponibles. */
    private String visibleOffer(Fixture f, int kits) {
        String id = readyOffer(f);
        if (kits > 0) {
            assertThat(stock(f.owner(), id, 0, kits).status()).isEqualTo(200);
        }
        ApiClient.Response published = publish(f.owner(), id, 2);
        assertThat(published.status()).as(published.body()).isEqualTo(200);
        admin.update("UPDATE offer SET valid_from = NULL, valid_until = current_date + 30 WHERE id = ?::uuid", id);
        return id;
    }

    private static List<String> ids(JsonNode offers) {
        List<String> ids = new ArrayList<>();
        offers.forEach(o -> ids.add(o.get("id").asString()));
        return ids;
    }

    private JsonNode offers(String query) {
        ApiClient.Response r = client().get(MARKET + "/offers?" + query);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return r.json();
    }

    @Test
    void anonymousBuyerFindsTheListAndSeesTheFrozenKitWithoutInternalData() {
        Fixture f = fixture();
        String id = visibleOffer(f, 4);
        ApiClient anonymous = client();

        String slug = f.institution().slug();
        JsonNode institutions = anonymous.get(MARKET + "/institutions?q=" + slug.substring(0, 6)).json();
        List<String> slugs = new ArrayList<>();
        institutions.get("items").forEach(i -> slugs.add(i.get("slug").asString()));
        assertThat(slugs).contains(slug);

        JsonNode lists = anonymous.get(MARKET + "/school-lists?institution=" + slug).json();
        assertThat(lists).hasSize(1);
        assertThat(lists.get(0).get("versionId").asString()).isEqualTo(f.versionId().toString());
        assertThat(lists.get(0).get("offerCount").asInt()).isEqualTo(1);
        assertThat(anonymous.get(MARKET + "/school-lists/" + f.versionId()).json().get("items")).hasSize(3);

        JsonNode search = offers("listVersionId=" + f.versionId());
        JsonNode card = search.get("offers").get(0);
        assertThat(card.get("id").asString()).isEqualTo(id);
        assertThat(card.get("price").asString()).isEqualTo("2000.00");
        assertThat(card.get("available").asBoolean()).isTrue();
        assertThat(card.get("mandatoryCovered").asInt()).isEqualTo(2);
        assertThat(card.get("mandatoryTotal").asInt()).isEqualTo(2);
        assertThat(card.get("optionalCovered").asInt()).isZero();
        assertThat(card.get("optionalTotal").asInt()).isEqualTo(1);
        assertThat(card.get("pickupCities").get(0).asString()).isEqualTo("Ciudad Ejemplo");
        assertThat(card.get("seller").get("slug").asString()).isEqualTo(f.store().slug());
        assertThat(search.get("facets").get("cities")).hasSize(1);

        ApiClient.Response detail = anonymous.get(MARKET + "/offers/" + id);
        assertThat(detail.status()).isEqualTo(200);
        JsonNode items = detail.json().get("items");
        assertThat(items.get(0).get("product").get("name").asString()).isEqualTo("Cuaderno A");
        assertThat(items.get(0).get("product").get("quantity").asInt()).isEqualTo(2);
        assertThat(items.get(0).get("product").get("substitutes").get(0).get("name").asString()).isEqualTo("Cuaderno B");
        assertThat(items.get(1).get("product").isNull()).as("opcional fuera del kit").isTrue();
        assertThat(detail.json().get("stores").get(0).get("name").asString()).isEqualTo("Sucursal Centro");

        // Nada interno: ni tenant, ni stock exacto, ni revision, ni ids/SKU de producto.
        for (String body : List.of(search.toString(), detail.body())) {
            assertThat(body).doesNotContain("tenant").doesNotContain("availableKits").doesNotContain("revision")
                    .doesNotContain(f.cuaderno().toString()).doesNotContain("OF-");
        }

        // El catalogo cambia despues de publicar: el portal muestra la copia.
        admin.update("UPDATE product SET name = 'Otro nombre' WHERE id = ?", f.cuaderno());
        assertThat(anonymous.get(MARKET + "/offers/" + id).json().get("items").get(0).get("product").get("name")
                .asString()).isEqualTo("Cuaderno A");
    }

    @Test
    void onlyPublishedCurrentAndValidOffersWithAnActiveStoreAreVisible() {
        Fixture f = fixture();
        String withStock = visibleOffer(f, 3);
        String outOfStock = visibleOffer(f, 0);
        String draft = readyOffer(f);
        String paused = visibleOffer(f, 2);
        action(f.owner(), paused, "pause");
        String archived = visibleOffer(f, 2);
        action(f.owner(), archived, "archive");
        String expired = visibleOffer(f, 2);
        admin.update("UPDATE offer SET valid_until = current_date - 2 WHERE id = ?::uuid", expired);
        String notStarted = visibleOffer(f, 2);
        admin.update("UPDATE offer SET valid_from = current_date + 3 WHERE id = ?::uuid", notStarted);
        String noStore = visibleOffer(f, 2);
        admin.update("DELETE FROM offer_store WHERE offer_id = ?::uuid", noStore);

        JsonNode search = offers("listVersionId=" + f.versionId());
        assertThat(ids(search.get("offers"))).as("con stock primero").containsExactly(withStock, outOfStock);
        assertThat(search.get("offers").get(1).get("available").asBoolean()).isFalse();
        assertThat(search.get("list").get("offerCount").asInt()).isEqualTo(2);
        assertThat(ids(offers("listVersionId=" + f.versionId() + "&inStock=true").get("offers"))).containsExactly(withStock);
        for (String hidden : List.of(draft, paused, archived, expired, notStarted, noStore)) {
            assertThat(client().get(MARKET + "/offers/" + hidden).status()).as(hidden).isEqualTo(404);
        }
    }

    @Test
    void newListVersionsAndSuspendedTenantsHideTheOffers() {
        Fixture f = fixture();
        String id = visibleOffer(f, 2);

        admin.update("UPDATE tenant SET status = 'SUSPENDED' WHERE id = ?", f.store().tenantId());
        assertThat(client().get(MARKET + "/offers/" + id).status()).as("libreria suspendida").isEqualTo(404);
        admin.update("UPDATE tenant SET status = 'VERIFIED' WHERE id = ?", f.store().tenantId());
        assertThat(client().get(MARKET + "/offers/" + id).status()).isEqualTo(200);

        UUID v2 = UUID.randomUUID();
        admin.update("UPDATE school_list_version SET status = 'SUPERSEDED' WHERE id = ?", f.versionId());
        admin.update("INSERT INTO school_list_version (id, tenant_id, list_id, version_number, data_origin) "
                + "VALUES (?, ?, ?, 2, 'synthetic')", v2, f.institution().tenantId(), f.listId());
        addItem(f.institution().tenantId(), v2, 1, "CUADERNOS", "Cuaderno v2", true);
        admin.update("UPDATE school_list_version SET status = 'PUBLISHED', published_at = now() WHERE id = ?", v2);
        assertThat(client().get(MARKET + "/offers/" + id).status()).as("version reemplazada").isEqualTo(404);
        assertThat(client().get(MARKET + "/offers?listVersionId=" + f.versionId()).status()).isEqualTo(404);
        JsonNode lists = client().get(MARKET + "/school-lists?institution=" + f.institution().slug()).json();
        assertThat(lists).hasSize(1);
        assertThat(lists.get(0).get("versionId").asString()).isEqualTo(v2.toString());
        assertThat(lists.get(0).get("offerCount").asInt()).isZero();

        admin.update("UPDATE tenant SET status = 'SUSPENDED' WHERE id = ?", f.institution().tenantId());
        assertThat(client().get(MARKET + "/school-lists?institution=" + f.institution().slug()).json()).isEmpty();
        assertThat(client().get(MARKET + "/school-lists/" + v2).status()).isEqualTo(404);
    }

    @Test
    void filtersNarrowTheOffersOfAList() {
        Fixture f = fixture();
        String a = visibleOffer(f, 2);
        String b = visibleOffer(f, 2);
        admin.update("UPDATE offer SET pay_online = true, deposit_type = 'PERCENT', deposit_value = 20 "
                + "WHERE id = ?::uuid", b);
        String v = "listVersionId=" + f.versionId();

        assertThat(ids(offers(v + "&payment=STORE").get("offers"))).containsExactlyInAnyOrder(a, b);
        assertThat(ids(offers(v + "&payment=DEPOSIT").get("offers"))).containsExactly(b);
        // Pago online: solo librerias con plan PRO (6c); en BASICO no se ofrece aunque la oferta lo tenga marcado.
        assertThat(ids(offers(v + "&payment=ONLINE").get("offers"))).isEmpty();
        assertThat(client().get(MARKET + "/offers/" + b).json().get("offer").get("payOnline").asBoolean()).isFalse();
        admin.update("UPDATE tenant SET plan = 'PRO' WHERE id = ?", f.store().tenantId());
        assertThat(ids(offers(v + "&payment=ONLINE").get("offers"))).containsExactly(b);
        assertThat(ids(offers(v + "&city=ciudad%20ejemplo").get("offers"))).hasSize(2);
        assertThat(ids(offers(v + "&city=Otra").get("offers"))).isEmpty();
        assertThat(ids(offers(v + "&seller=" + f.store().slug()).get("offers"))).hasSize(2);
        assertThat(ids(offers(v + "&seller=otra-libreria").get("offers"))).isEmpty();
        JsonNode deposit = client().get(MARKET + "/offers/" + b).json().get("offer").get("deposit");
        assertThat(deposit.get("type").asString()).isEqualTo("PERCENT");
        assertThat(deposit.get("value").asString()).isEqualTo("20.00");
    }

    @Test
    void publicEndpointsAreReadOnlyAndValidateTheirInput() {
        Fixture f = fixture();
        visibleOffer(f, 1);
        ApiClient anonymous = client();

        assertThat(anonymous.get(MARKET + "/institutions?q=%25").json().get("totalElements").asInt())
                .as("% es texto, no comodin").isZero();
        assertThat(anonymous.get(MARKET + "/institutions?q=" + "x".repeat(101)).status()).isEqualTo(400);
        assertThat(anonymous.get(MARKET + "/institutions?size=51").status()).isEqualTo(400);
        assertThat(anonymous.get(MARKET + "/school-lists?institution=No%20Valido").status()).isEqualTo(400);
        assertThat(anonymous.get(MARKET + "/offers?listVersionId=" + UUID.randomUUID()).status()).isEqualTo(404);
        assertThat(anonymous.get(MARKET + "/offers/no-es-uuid").status()).isEqualTo(400);
        assertThat(anonymous.get(MARKET + "/offers?listVersionId=" + f.versionId() + "&payment=CARD").status())
                .isEqualTo(400);
        assertThat(anonymous.postJson(MARKET + "/offers", "{}").status()).as("solo GET").isIn(401, 403);

        // Con sesion de cualquier tipo se ve lo mismo y nunca lo privado de la propia libreria.
        ApiClient owner = f.owner();
        assertThat(owner.get(MARKET + "/offers?listVersionId=" + f.versionId()).json().get("offers")).hasSize(1);
        ApiClient institution = loggedIn(f.institution().admin().email());
        assertThat(institution.get(MARKET + "/offers?listVersionId=" + f.versionId()).json().get("offers")).hasSize(1);
    }
}
