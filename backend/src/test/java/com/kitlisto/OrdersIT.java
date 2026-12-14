package com.kitlisto;

import com.kitlisto.orders.OrderMaintenance;
import com.kitlisto.providers.EmailSender;
import com.kitlisto.providers.fake.FakeEmailSender;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/** Pedidos de compradores invitados (Fase 5a): reserva, enlace privado, idempotencia, ciclo, vencimiento y aislamiento. */
class OrdersIT extends AbstractOfferIT {

    private static final String ORDERS = "/api/v1/orders";
    private static final String BOOKSTORE_ORDERS = "/api/v1/bookstore/orders";

    @Autowired
    private OrderMaintenance maintenance;
    @Autowired
    private FakeEmailSender email;

    /** Oferta publicada y visible hoy con {@code kits} disponibles. */
    private String visibleOffer(Fixture f, int kits) {
        String id = readyOffer(f);
        if (kits > 0) {
            assertThat(stock(f.owner(), id, 0, kits).status()).isEqualTo(200);
        }
        ApiClient.Response published = publish(f.owner(), id, 2);
        assertThat(published.status()).as(published.body()).isEqualTo(200);
        admin.update("UPDATE offer SET valid_from = NULL, valid_until = current_date + 60 WHERE id = ?::uuid", id);
        return id;
    }

    /** Comprador anonimo con la cookie CSRF ya obtenida (como hace el frontend). */
    private ApiClient buyer() {
        ApiClient api = client();
        api.fetchCsrf();
        return api;
    }

    private static String body(String offerId, String storeId, int quantity, String emailAddress, String phone) {
        return "{\"offerId\":\"" + offerId + "\",\"storeId\":\"" + storeId + "\",\"quantity\":" + quantity
                + ",\"buyerName\":\"Adulto Ficticio\",\"buyerEmail\":" + (emailAddress == null ? "null" : "\"" + emailAddress + "\"")
                + ",\"buyerPhone\":" + (phone == null ? "null" : "\"" + phone + "\"") + ",\"acceptTerms\":true}";
    }

    private static ApiClient.Response order(ApiClient api, String json, UUID key) {
        return api.postJson(ORDERS, json, "Idempotency-Key", key.toString());
    }

    private ApiClient.Response order(Fixture f, String offerId, int quantity) {
        return order(buyer(), body(offerId, f.storeId(), quantity, "comprador@example.test", null), UUID.randomUUID());
    }

    private static ApiClient.Response current(ApiClient api, String token) {
        return api.get(ORDERS + "/current", "X-Order-Token", token);
    }

    private int stockOf(String offerId) {
        return admin.queryForObject("SELECT available_kits FROM offer WHERE id = ?::uuid", Integer.class, offerId);
    }

    private String statusOf(String offerId) {
        return admin.queryForObject("SELECT status FROM offer WHERE id = ?::uuid", String.class, offerId);
    }

    private UUID orderId(String code) {
        return admin.queryForObject("SELECT id FROM customer_order WHERE code = ?", UUID.class, code);
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void guestOrderReservesStockKeepsASnapshotAndGivesAPrivateLink() throws Exception {
        Fixture f = fixture();
        String offerId = visibleOffer(f, 3);
        ApiClient buyer = buyer();
        UUID key = UUID.randomUUID();
        String json = body(offerId, f.storeId(), 2, "comprador@example.test", "+54 388 400-0000");

        ApiClient.Response created = order(buyer, json, key);
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        assertThat(created.header("Cache-Control")).contains("no-store");
        String token = created.json().get("accessToken").asString();
        assertThat(token).matches("[A-Za-z0-9_-]{43}");
        JsonNode o = created.json().get("order");
        assertThat(o.get("code").asString()).matches("KL-[0-9A-F]{8}");
        assertThat(o.get("status").asString()).isEqualTo("REQUESTED");
        assertThat(o.get("unitPrice").asString()).isEqualTo("2000.00");
        assertThat(o.get("total").asString()).isEqualTo("4000.00");
        assertThat(o.get("paymentMethod").asString()).isEqualTo("PAY_AT_STORE");
        assertThat(o.get("sellerName").asString()).isNotBlank();
        assertThat(o.get("pickup").get("name").asString()).isEqualTo("Sucursal Centro");
        assertThat(o.get("items").get(0).get("productName").asString()).isEqualTo("Cuaderno A");
        assertThat(o.get("items").get(1).get("productName").isNull()).isTrue();
        assertThat(o.get("cancellable").asBoolean()).isTrue();
        assertThat(o.get("expiresAt").isNull()).isFalse();
        assertThat(created.body()).doesNotContain(f.store().tenantId().toString()).doesNotContain(key.toString());

        // Stock reservado en la misma transaccion; solo se guarda el hash del enlace.
        assertThat(stockOf(offerId)).isEqualTo(1);
        assertThat(admin.queryForObject("SELECT count(*) FROM customer_order WHERE access_token_hash = ?", Integer.class,
                sha256(token))).isEqualTo(1);
        assertThat(admin.queryForObject("SELECT count(*) FROM customer_order WHERE access_token_hash = ?", Integer.class,
                token)).isZero();

        // Email simulado: solo plantilla fija y la ruta del enlace.
        List<FakeEmailSender.OutboxEntry> sent = email.outbox().stream()
                .filter(e -> e.actionUrl().equals("/kits/pedido/" + token)).toList();
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).subject()).isEqualTo(EmailSender.Template.ORDER_CREATED.subject());

        // El enlace muestra el pedido; la libreria lo ve con los datos de contacto.
        ApiClient.Response viewed = current(client(), token);
        assertThat(viewed.status()).as(viewed.body()).isEqualTo(200);
        assertThat(viewed.json().get("code").asString()).isEqualTo(o.get("code").asString());
        assertThat(viewed.json().get("buyer").get("email").asString()).isEqualTo("comprador@example.test");
        JsonNode list = f.owner().get(BOOKSTORE_ORDERS).json();
        assertThat(list.get("items").get(0).get("code").asString()).isEqualTo(o.get("code").asString());
        assertThat(list.get("items").get(0).get("buyerName").asString()).isEqualTo("Adulto Ficticio");
        UUID id = orderId(o.get("code").asString());
        JsonNode detail = f.owner().get(BOOKSTORE_ORDERS + "/" + id).json();
        assertThat(detail.get("buyer").get("phone").asString()).isEqualTo("+54 388 400-0000");
        assertThat(detail.get("items")).hasSize(3);

        // Reintento con la misma clave: mismo pedido, enlace nuevo, sin reservar de nuevo; el viejo deja de valer.
        ApiClient.Response replay = order(buyer, json, key);
        assertThat(replay.status()).as(replay.body()).isEqualTo(200);
        assertThat(replay.json().get("replayed").asBoolean()).isTrue();
        assertThat(replay.json().get("order").get("code").asString()).isEqualTo(o.get("code").asString());
        String newToken = replay.json().get("accessToken").asString();
        assertThat(newToken).isNotEqualTo(token);
        assertThat(stockOf(offerId)).isEqualTo(1);
        assertThat(current(client(), token).status()).isEqualTo(404);
        assertThat(current(client(), newToken).status()).isEqualTo(200);

        // Misma clave con otra solicitud: 409 y nada cambia.
        ApiClient.Response conflict = order(buyer, body(offerId, f.storeId(), 1, "otro@example.test", null), key);
        assertThat(conflict.status()).isEqualTo(409);
        assertThat(code(conflict)).isEqualTo("IDEMPOTENCY_CONFLICT");
        assertThat(stockOf(offerId)).isEqualTo(1);
    }

    @Test
    void twoBuyersCannotTakeTheLastKitAndCancellingReleasesIt() throws Exception {
        Fixture f = fixture();
        String offerId = visibleOffer(f, 1);
        String json = body(offerId, f.storeId(), 1, null, "3884000000");
        ApiClient a = buyer();
        ApiClient b = buyer();
        CompletableFuture<ApiClient.Response> first = CompletableFuture.supplyAsync(() -> order(a, json, UUID.randomUUID()));
        CompletableFuture<ApiClient.Response> second = CompletableFuture.supplyAsync(() -> order(b, json, UUID.randomUUID()));
        List<ApiClient.Response> results = List.of(first.get(), second.get());

        assertThat(results).extracting(ApiClient.Response::status).containsExactlyInAnyOrder(201, 409);
        ApiClient.Response lost = results.stream().filter(r -> r.status() == 409).findFirst().orElseThrow();
        assertThat(code(lost)).isEqualTo("NOT_ENOUGH_STOCK");
        assertThat(stockOf(offerId)).isZero();
        assertThat(statusOf(offerId)).isEqualTo("OUT_OF_STOCK");
        assertThat(client().get("/api/v1/marketplace/offers/" + offerId).json().get("offer").get("available").asBoolean())
                .isFalse();
        // Sin stock: un pedido nuevo recibe 409 aunque la oferta se siga mostrando.
        assertThat(code(order(f, offerId, 1))).isEqualTo("NOT_ENOUGH_STOCK");

        String token = results.stream().filter(r -> r.status() == 201).findFirst().orElseThrow().json()
                .get("accessToken").asString();
        ApiClient.Response cancelled = buyer().postJson(ORDERS + "/current/cancel", null, "X-Order-Token", token);
        assertThat(cancelled.status()).as(cancelled.body()).isEqualTo(200);
        assertThat(cancelled.json().get("status").asString()).isEqualTo("CANCELLED");
        assertThat(cancelled.json().get("cancellable").asBoolean()).isFalse();
        assertThat(stockOf(offerId)).isEqualTo(1);
        assertThat(statusOf(offerId)).isEqualTo("PUBLISHED");
        // Cancelar dos veces: 409.
        ApiClient.Response again = buyer().postJson(ORDERS + "/current/cancel", null, "X-Order-Token", token);
        assertThat(again.status()).isEqualTo(409);
        assertThat(code(again)).isEqualTo("INVALID_ORDER_TRANSITION");
    }

    @Test
    void bookstoreConfirmsPreparesAndDeliversWhileStaffCannotConfirmOrReject() {
        Fixture f = fixture();
        String offerId = visibleOffer(f, 3);
        ApiClient.Response created = order(f, offerId, 1);
        String token = created.json().get("accessToken").asString();
        UUID id = orderId(created.json().get("order").get("code").asString());
        ApiClient staff = loggedIn(f.store().staff().email());

        assertThat(staff.get(BOOKSTORE_ORDERS + "/" + id).status()).isEqualTo(200);
        assertThat(staff.postJson(BOOKSTORE_ORDERS + "/" + id + "/confirm", null).status()).isEqualTo(403);
        assertThat(staff.postJson(BOOKSTORE_ORDERS + "/" + id + "/reject", null).status()).isEqualTo(403);
        ApiClient.Response early = f.owner().postJson(BOOKSTORE_ORDERS + "/" + id + "/complete", null);
        assertThat(early.status()).isEqualTo(409);
        assertThat(code(early)).isEqualTo("INVALID_ORDER_TRANSITION");

        ApiClient.Response confirmed = f.owner().postJson(BOOKSTORE_ORDERS + "/" + id + "/confirm", null);
        assertThat(confirmed.status()).as(confirmed.body()).isEqualTo(200);
        assertThat(confirmed.json().get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(confirmed.json().get("expiresAt").isNull()).isTrue();
        assertThat(staff.postJson(BOOKSTORE_ORDERS + "/" + id + "/prepare", null).json().get("status").asString())
                .isEqualTo("PREPARING");
        // Ya en preparacion: el comprador no puede cancelar.
        ApiClient.Response late = buyer().postJson(ORDERS + "/current/cancel", null, "X-Order-Token", token);
        assertThat(late.status()).isEqualTo(409);
        assertThat(staff.postJson(BOOKSTORE_ORDERS + "/" + id + "/ready", null).json().get("status").asString())
                .isEqualTo("READY_FOR_PICKUP");
        ApiClient.Response done = staff.postJson(BOOKSTORE_ORDERS + "/" + id + "/complete", null);
        assertThat(done.json().get("status").asString()).isEqualTo("COMPLETED");
        assertThat(done.json().get("closedAt").isNull()).isFalse();
        assertThat(stockOf(offerId)).as("entregado: el stock no vuelve").isEqualTo(2);

        // Rechazo: libera el stock y el comprador ve el motivo.
        ApiClient.Response other = order(f, offerId, 2);
        UUID otherId = orderId(other.json().get("order").get("code").asString());
        assertThat(stockOf(offerId)).isZero();
        ApiClient.Response rejected = f.owner().postJson(BOOKSTORE_ORDERS + "/" + otherId + "/reject",
                "{\"reason\":\"Falta un artículo ficticio\"}");
        assertThat(rejected.status()).as(rejected.body()).isEqualTo(200);
        assertThat(stockOf(offerId)).isEqualTo(2);
        assertThat(statusOf(offerId)).isEqualTo("PUBLISHED");
        JsonNode seen = current(client(), other.json().get("accessToken").asString()).json();
        assertThat(seen.get("status").asString()).isEqualTo("REJECTED");
        assertThat(seen.get("rejectReason").asString()).isEqualTo("Falta un artículo ficticio");

        JsonNode filtered = f.owner().get(BOOKSTORE_ORDERS + "?status=REJECTED").json();
        assertThat(filtered.get("totalElements").asInt()).isEqualTo(1);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id = ? AND action LIKE 'ORDER_%'",
                Integer.class, id)).isEqualTo(5);
    }

    @Test
    void pendingOrdersExpireAfter48HoursAndReleaseStock() {
        Fixture f = fixture();
        String offerId = visibleOffer(f, 2);
        ApiClient.Response first = order(f, offerId, 1);
        assertThat(stockOf(offerId)).isEqualTo(1);

        clock.advance(Duration.ofHours(47));
        maintenance.expireDue();
        assertThat(current(client(), first.json().get("accessToken").asString()).json().get("status").asString())
                .isEqualTo("REQUESTED");

        clock.advance(Duration.ofHours(2));
        assertThat(maintenance.expireDue()).isGreaterThanOrEqualTo(1);
        JsonNode expired = current(client(), first.json().get("accessToken").asString()).json();
        assertThat(expired.get("status").asString()).isEqualTo("EXPIRED");
        assertThat(expired.get("cancellable").asBoolean()).isFalse();
        assertThat(stockOf(offerId)).isEqualTo(2);

        // Aunque la tarea aun no haya corrido, un pendiente vencido no se confirma: se vence y libera al tocarlo.
        ApiClient.Response second = order(f, offerId, 2);
        UUID secondId = orderId(second.json().get("order").get("code").asString());
        assertThat(stockOf(offerId)).isZero();
        clock.advance(Duration.ofHours(49));
        ApiClient owner = loggedIn(f.store().owner().email()); // la sesion anterior vencio (12 h de vida absoluta)
        ApiClient.Response confirm = owner.postJson(BOOKSTORE_ORDERS + "/" + secondId + "/confirm", null);
        assertThat(confirm.status()).isEqualTo(409);
        assertThat(confirm.json().get("status").asString()).isEqualTo("EXPIRED");
        assertThat(admin.queryForObject("SELECT status FROM customer_order WHERE id = ?", String.class, secondId))
                .isEqualTo("EXPIRED");
        assertThat(stockOf(offerId)).isEqualTo(2);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'ORDER_EXPIRED' AND actor_type = 'SYSTEM' "
                + "AND tenant_id = ?", Integer.class, f.store().tenantId())).isEqualTo(2);
    }

    @Test
    void closedOrdersAreAnonymizedAfterTheRetentionPeriod() {
        Fixture f = fixture();
        String offerId = visibleOffer(f, 2);
        ApiClient.Response created = order(f, offerId, 1);
        String token = created.json().get("accessToken").asString();
        UUID id = orderId(created.json().get("order").get("code").asString());
        assertThat(buyer().postJson(ORDERS + "/current/cancel", null, "X-Order-Token", token).status()).isEqualTo(200);

        maintenance.anonymizeDue();
        assertThat(current(client(), token).status()).as("dentro del plazo").isEqualTo(200);

        admin.update("UPDATE customer_order SET closed_at = closed_at - interval '400 days' WHERE id = ?", id);
        assertThat(maintenance.anonymizeDue()).isGreaterThanOrEqualTo(1);
        assertThat(current(client(), token).status()).isEqualTo(404);
        JsonNode detail = f.owner().get(BOOKSTORE_ORDERS + "/" + id).json();
        assertThat(detail.get("anonymized").asBoolean()).isTrue();
        assertThat(detail.get("buyer").get("name").isNull()).isTrue();
        assertThat(detail.get("buyer").get("email").isNull()).isTrue();
        assertThat(detail.get("total").asString()).isEqualTo("2000.00");
        assertThat(admin.queryForObject("SELECT access_token_hash IS NULL AND buyer_email IS NULL FROM customer_order "
                + "WHERE id = ?", Boolean.class, id)).isTrue();
    }

    @Test
    void anotherBookstoreNeverSeesOrActsOnTheOrder() {
        Fixture f = fixture();
        String offerId = visibleOffer(f, 2);
        ApiClient.Response created = order(f, offerId, 1);
        UUID id = orderId(created.json().get("order").get("code").asString());
        TestData.Bookstore other = data.createBookstore();
        ApiClient intruder = loggedIn(other.owner().email());

        assertThat(intruder.get(BOOKSTORE_ORDERS + "/" + id).status()).isEqualTo(404);
        assertThat(intruder.postJson(BOOKSTORE_ORDERS + "/" + id + "/confirm", null).status()).isEqualTo(404);
        assertThat(intruder.postJson(BOOKSTORE_ORDERS + "/" + id + "/reject", null).status()).isEqualTo(404);
        assertThat(intruder.get(BOOKSTORE_ORDERS).json().get("totalElements").asInt()).isZero();
        assertThat(intruder.get(BOOKSTORE_ORDERS + "?tenantId=" + f.store().tenantId()).status()).isEqualTo(400);
        assertThat(intruder.get(BOOKSTORE_ORDERS + "/" + id, "X-Tenant-Id", f.store().tenantId().toString()).status())
                .isEqualTo(400);
        assertThat(admin.queryForObject("SELECT status FROM customer_order WHERE id = ?", String.class, id))
                .isEqualTo("REQUESTED");
        // Un comprador sin enlace no ve pedidos (ni la lista de la libreria).
        assertThat(client().get(BOOKSTORE_ORDERS).status()).isEqualTo(401);
    }

    @Test
    void invalidRequestsAreRejectedWithoutReservingStock() {
        Fixture f = fixture();
        String offerId = visibleOffer(f, 3);
        ApiClient buyer = buyer();

        ApiClient.Response noContact = order(buyer, body(offerId, f.storeId(), 1, null, null), UUID.randomUUID());
        assertThat(noContact.status()).isEqualTo(400);
        assertThat(code(noContact)).isEqualTo("ORDER_INVALID");
        assertThat(order(buyer, body(offerId, f.storeId(), 1, "no-es-email", null), UUID.randomUUID()).status())
                .isEqualTo(400);
        assertThat(order(buyer, body(offerId, f.storeId(), 1, null, "abc"), UUID.randomUUID()).status()).isEqualTo(400);
        assertThat(order(buyer, body(offerId, f.storeId(), 4, "c@example.test", null), UUID.randomUUID()).status())
                .isEqualTo(400);
        assertThat(order(buyer, body(offerId, f.storeId(), 1, "c@example.test", null).replace("\"acceptTerms\":true",
                "\"acceptTerms\":false"), UUID.randomUUID()).status()).isEqualTo(400);
        String withTenant = body(offerId, f.storeId(), 1, "c@example.test", null)
                .replace("{", "{\"tenantId\":\"" + f.store().tenantId() + "\",");
        assertThat(order(buyer, withTenant, UUID.randomUUID()).status()).isEqualTo(400);
        String withPrice = body(offerId, f.storeId(), 1, "c@example.test", null).replace("{", "{\"total\":\"1.00\",");
        assertThat(order(buyer, withPrice, UUID.randomUUID()).status()).isEqualTo(400);
        assertThat(buyer.postJson(ORDERS, body(offerId, f.storeId(), 1, "c@example.test", null)).status())
                .as("sin Idempotency-Key").isEqualTo(400);
        assertThat(buyer.postJsonWithoutCsrf(ORDERS, body(offerId, f.storeId(), 1, "c@example.test", null),
                "Idempotency-Key", UUID.randomUUID().toString()).status()).as("sin CSRF").isEqualTo(403);
        assertThat(order(buyer, body(UUID.randomUUID().toString(), f.storeId(), 1, "c@example.test", null),
                UUID.randomUUID()).status()).as("oferta inexistente").isEqualTo(404);
        assertThat(code(order(buyer, body(offerId, UUID.randomUUID().toString(), 1, "c@example.test", null),
                UUID.randomUUID()))).as("sucursal ajena").isEqualTo("OFFER_NOT_ORDERABLE");
        assertThat(stockOf(offerId)).isEqualTo(3);

        // Borrador: invisible (404). Forma de pago que la oferta no acepta: 409.
        String draft = create(f.owner(), f.versionId(), false).json().get("offer").get("id").asString();
        assertThat(order(f, draft, 1).status()).isEqualTo(404);
        admin.update("UPDATE offer SET pay_at_store = false, pay_online = true WHERE id = ?::uuid", offerId);
        ApiClient.Response onlineOnly = order(f, offerId, 1);
        assertThat(onlineOnly.status()).isEqualTo(409);
        assertThat(code(onlineOnly)).isEqualTo("OFFER_NOT_ORDERABLE");
        assertThat(stockOf(offerId)).isEqualTo(3);

        // Enlaces invalidos o inexistentes: 404 sin distinguir.
        assertThat(current(client(), "corto").status()).isEqualTo(404);
        assertThat(current(client(), "A".repeat(43)).status()).isEqualTo(404);
        assertThat(buyer().postJson(ORDERS + "/current/cancel", null, "X-Order-Token", "A".repeat(43)).status())
                .isEqualTo(404);
        assertThat(admin.queryForObject("SELECT count(*) FROM customer_order WHERE offer_id = ?::uuid", Integer.class,
                offerId)).isZero();
    }

    @Test
    void orderCreationIsRateLimitedPerIp() {
        Fixture f = fixture();
        String offerId = visibleOffer(f, 3);
        ApiClient buyer = buyer();
        int limited = 0;
        for (int i = 0; i < 18; i++) {
            ApiClient.Response r = order(buyer, body(offerId, f.storeId(), 1, null, null), UUID.randomUUID());
            if (r.status() == 429) {
                limited++;
                assertThat(code(r)).isEqualTo("ORDER_RATE_LIMITED");
                assertThat(r.header("Retry-After")).isPresent();
            }
        }
        assertThat(limited).isGreaterThanOrEqualTo(3);
    }
}
