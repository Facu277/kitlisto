package com.kitlisto;

import com.kitlisto.orders.OrderMaintenance;
import com.kitlisto.testsupport.ApiClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Sena y pago online simulados (Fase 5b): el comprador paga al pedir, el pedido espera el pago 10 minutos con el stock
 * reservado, el monto lo calcula el servidor y cerrar un pedido pagado lo reembolsa todo (reembolso simulado).
 */
class PaymentsIT extends AbstractOfferIT {

    private static final String ORDERS = "/api/v1/orders";
    private static final String BOOKSTORE_ORDERS = "/api/v1/bookstore/orders";

    @Autowired
    private OrderMaintenance maintenance;

    /** Oferta publicada (2000 por kit) con 3 kits, visible hoy y con las formas de cobro dadas. */
    private String offer(Fixture f, boolean payAtStore, String depositType, String depositValue, boolean online) {
        String id = readyOffer(f);
        assertThat(stock(f.owner(), id, 0, 3).status()).isEqualTo(200);
        assertThat(publish(f.owner(), id, 2).status()).isEqualTo(200);
        admin.update("UPDATE offer SET valid_from = NULL, valid_until = current_date + 60, pay_at_store = ?, "
                + "deposit_type = ?, deposit_value = ?::numeric, pay_online = ? WHERE id = ?::uuid",
                payAtStore, depositType, depositValue, online, id);
        if (online) { // el pago online es del plan PRO (6c)
            admin.update("UPDATE tenant SET plan = 'PRO' WHERE id = ?", f.store().tenantId());
        }
        return id;
    }

    private ApiClient buyer() {
        ApiClient api = client();
        api.fetchCsrf();
        return api;
    }

    private static String body(String offerId, String storeId, int quantity, String method) {
        return "{\"offerId\":\"" + offerId + "\",\"storeId\":\"" + storeId + "\",\"quantity\":" + quantity
                + ",\"paymentMethod\":\"" + method + "\",\"buyerName\":\"Adulto Ficticio\","
                + "\"buyerEmail\":\"comprador@example.test\",\"buyerPhone\":null,\"acceptTerms\":true}";
    }

    private ApiClient.Response order(ApiClient buyer, Fixture f, String offerId, int quantity, String method) {
        return buyer.postJson(ORDERS, body(offerId, f.storeId(), quantity, method), "Idempotency-Key",
                UUID.randomUUID().toString());
    }

    private static ApiClient.Response pay(ApiClient buyer, String token, String outcome, UUID key) {
        return buyer.postJson(ORDERS + "/current/payments", "{\"outcome\":\"" + outcome + "\"}", "X-Order-Token", token,
                "Idempotency-Key", key.toString());
    }

    private static ApiClient.Response resolve(ApiClient buyer, String token, String paymentId, String outcome) {
        return buyer.postJson(ORDERS + "/current/payments/" + paymentId + "/resolve",
                "{\"outcome\":\"" + outcome + "\"}", "X-Order-Token", token);
    }

    private int stockOf(String offerId) {
        return admin.queryForObject("SELECT available_kits FROM offer WHERE id = ?::uuid", Integer.class, offerId);
    }

    private String bookstoreId(String code) {
        return admin.queryForObject("SELECT id FROM customer_order WHERE code = ?", UUID.class, code).toString();
    }

    private static JsonNode payment(ApiClient.Response r) {
        return r.json().get("payment");
    }

    @Test
    void percentDepositIsPaidAtOrderTimeAndRefundedWhenTheBookstoreRejects() {
        Fixture f = fixture();
        String offerId = offer(f, true, "PERCENT", "25", false);
        ApiClient buyer = buyer();
        Instant before = clock.instant();

        ApiClient.Response created = order(buyer, f, offerId, 2, "DEPOSIT");
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        JsonNode o = created.json().get("order");
        String token = created.json().get("accessToken").asString();
        assertThat(o.get("status").asString()).isEqualTo("AWAITING_DEPOSIT");
        assertThat(o.get("payment").get("payNow").asString()).isEqualTo("1000.00");
        assertThat(o.get("payment").get("payAtStore").asString()).isEqualTo("3000.00");
        assertThat(o.get("payment").get("paid").asString()).isEqualTo("0.00");
        assertThat(Instant.parse(o.get("expiresAt").asString())).isCloseTo(before.plus(Duration.ofMinutes(10)), within(1, ChronoUnit.MILLIS));
        assertThat(stockOf(offerId)).as("el stock se reserva mientras espera el pago").isEqualTo(1);

        // La libreria no confirma un pedido que espera el pago.
        String id = bookstoreId(o.get("code").asString());
        ApiClient.Response early = f.owner().postJson(BOOKSTORE_ORDERS + "/" + id + "/confirm", null);
        assertThat(early.status()).isEqualTo(409);
        assertThat(code(early)).isEqualTo("INVALID_ORDER_TRANSITION");

        // Rechazado: sigue esperando y se puede reintentar.
        ApiClient.Response rejected = pay(buyer, token, "REJECTED", UUID.randomUUID());
        assertThat(rejected.status()).as(rejected.body()).isEqualTo(200);
        assertThat(rejected.json().get("status").asString()).isEqualTo("AWAITING_DEPOSIT");
        assertThat(payment(rejected).get("attempts").get(0).get("status").asString()).isEqualTo("REJECTED");

        UUID key = UUID.randomUUID();
        ApiClient.Response approved = pay(buyer, token, "APPROVED", key);
        assertThat(approved.json().get("status").asString()).isEqualTo("REQUESTED");
        assertThat(payment(approved).get("paid").asString()).isEqualTo("1000.00");
        assertThat(Instant.parse(approved.json().get("expiresAt").asString()))
                .as("ahora corre el plazo de 48 h de la libreria").isCloseTo(clock.instant().plus(Duration.ofHours(48)), within(1, ChronoUnit.MILLIS));
        // Repetir la misma clave no cobra dos veces.
        assertThat(pay(buyer, token, "APPROVED", key).status()).isEqualTo(200);
        assertThat(admin.queryForObject("SELECT count(*) FROM order_payment WHERE order_id = ?::uuid", Integer.class, id))
                .isEqualTo(2);
        // Otro cobro con el pedido ya pagado: 409.
        assertThat(code(pay(buyer, token, "APPROVED", UUID.randomUUID()))).isEqualTo("INVALID_ORDER_TRANSITION");

        // La libreria ve lo pagado y el saldo.
        ApiClient.Response detail = f.owner().get(BOOKSTORE_ORDERS + "/" + id);
        assertThat(payment(detail).get("paid").asString()).isEqualTo("1000.00");
        assertThat(payment(detail).get("payAtStore").asString()).isEqualTo("3000.00");

        ApiClient.Response reject = f.owner().postJson(BOOKSTORE_ORDERS + "/" + id + "/reject", "{\"reason\":null}");
        assertThat(reject.status()).as(reject.body()).isEqualTo(200);
        assertThat(payment(reject).get("paid").asString()).isEqualTo("0.00");
        assertThat(admin.queryForObject("SELECT status FROM order_payment WHERE order_id = ?::uuid AND idempotency_key = ?",
                String.class, id, key)).isEqualTo("REFUNDED_SIMULATED");
        assertThat(stockOf(offerId)).isEqualTo(3);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'PAYMENT_REFUNDED' "
                + "AND entity_id = (SELECT id FROM order_payment WHERE idempotency_key = ?)", Integer.class, key)).isOne();
    }

    @Test
    void fixedDepositIsPerKitOnlinePaysTheTotalAndAmountsNeverComeFromTheClient() {
        Fixture f = fixture();
        String offerId = offer(f, false, "FIXED", "1500", true);
        ApiClient buyer = buyer();

        JsonNode deposit = order(buyer, f, offerId, 2, "DEPOSIT").json().get("order").get("payment");
        assertThat(deposit.get("payNow").asString()).isEqualTo("3000.00");
        assertThat(deposit.get("payAtStore").asString()).isEqualTo("1000.00");

        ApiClient.Response online = order(buyer, f, offerId, 1, "ONLINE");
        assertThat(online.json().get("order").get("status").asString()).isEqualTo("AWAITING_ONLINE_PAYMENT");
        assertThat(online.json().get("order").get("payment").get("payNow").asString()).isEqualTo("2000.00");
        assertThat(online.json().get("order").get("payment").get("payAtStore").asString()).isEqualTo("0.00");
        assertThat(stockOf(offerId)).isZero();

        // Sin pago en el local: 409, y no se reserva nada.
        admin.update("UPDATE offer SET available_kits = 3, status = 'PUBLISHED' WHERE id = ?::uuid", offerId);
        ApiClient.Response atStore = order(buyer, f, offerId, 1, "PAY_AT_STORE");
        assertThat(atStore.status()).isEqualTo(409);
        assertThat(code(atStore)).isEqualTo("OFFER_NOT_ORDERABLE");
        assertThat(stockOf(offerId)).isEqualTo(3);

        // Montos o estados enviados por el cliente: 400.
        String withAmount = body(offerId, f.storeId(), 1, "ONLINE").replace("{", "{\"payNowAmount\":\"1.00\",");
        assertThat(buyer.postJson(ORDERS, withAmount, "Idempotency-Key", UUID.randomUUID().toString()).status())
                .isEqualTo(400);
        assertThat(buyer.postJson(ORDERS, body(offerId, f.storeId(), 1, "TARJETA"), "Idempotency-Key",
                UUID.randomUUID().toString()).status()).isEqualTo(400);
        String token = online.json().get("accessToken").asString();
        assertThat(buyer.postJson(ORDERS + "/current/payments", "{\"outcome\":\"APPROVED\",\"amount\":\"1.00\"}",
                "X-Order-Token", token, "Idempotency-Key", UUID.randomUUID().toString()).status()).isEqualTo(400);
        assertThat(pay(buyer, token, "REFUNDED_SIMULATED", UUID.randomUUID()).status()).isEqualTo(400);
        // Sin CSRF o con un enlace inventado.
        assertThat(client().postJsonWithoutCsrf(ORDERS + "/current/payments", "{\"outcome\":\"APPROVED\"}",
                "X-Order-Token", token, "Idempotency-Key", UUID.randomUUID().toString()).status()).isEqualTo(403);
        assertThat(pay(buyer, "A".repeat(43), "APPROVED", UUID.randomUUID()).status()).isEqualTo(404);
    }

    @Test
    void pendingPaymentIsResolvedLaterAndRefundedWhenTheBuyerCancels() {
        Fixture f = fixture();
        String offerId = offer(f, true, null, null, true);
        ApiClient buyer = buyer();
        String token = order(buyer, f, offerId, 1, "ONLINE").json().get("accessToken").asString();

        ApiClient.Response pending = pay(buyer, token, "PENDING", UUID.randomUUID());
        assertThat(pending.json().get("status").asString()).isEqualTo("AWAITING_ONLINE_PAYMENT");
        String paymentId = payment(pending).get("attempts").get(0).get("id").asString();
        ApiClient.Response second = pay(buyer, token, "APPROVED", UUID.randomUUID());
        assertThat(second.status()).isEqualTo(409);
        assertThat(code(second)).isEqualTo("PAYMENT_IN_PROGRESS");
        assertThat(resolve(buyer, token, paymentId, "PENDING").status()).isEqualTo(400);
        assertThat(resolve(buyer, token, UUID.randomUUID().toString(), "APPROVED").status()).isEqualTo(404);

        ApiClient.Response approved = resolve(buyer, token, paymentId, "APPROVED");
        assertThat(approved.status()).as(approved.body()).isEqualTo(200);
        assertThat(approved.json().get("status").asString()).isEqualTo("REQUESTED");
        assertThat(payment(approved).get("paid").asString()).isEqualTo("2000.00");
        assertThat(resolve(buyer, token, paymentId, "APPROVED").status()).as("idempotente").isEqualTo(200);
        assertThat(code(resolve(buyer, token, paymentId, "REJECTED"))).isEqualTo("INVALID_ORDER_TRANSITION");

        ApiClient.Response cancelled = buyer.postJson(ORDERS + "/current/cancel", null, "X-Order-Token", token);
        assertThat(cancelled.json().get("status").asString()).isEqualTo("CANCELLED");
        assertThat(payment(cancelled).get("attempts").get(0).get("status").asString()).isEqualTo("REFUNDED_SIMULATED");
        assertThat(payment(cancelled).get("paid").asString()).isEqualTo("0.00");
        assertThat(stockOf(offerId)).isEqualTo(3);
    }

    @Test
    void unpaidOrdersExpireAfterTenMinutesReleasingStockAndThePendingPayment() {
        Fixture f = fixture();
        String offerId = offer(f, true, "PERCENT", "50", true);
        ApiClient buyer = buyer();
        String pendingToken = order(buyer, f, offerId, 1, "DEPOSIT").json().get("accessToken").asString();
        String paymentId = payment(pay(buyer, pendingToken, "PENDING", UUID.randomUUID())).get("attempts").get(0)
                .get("id").asString();
        String idleToken = order(buyer, f, offerId, 2, "ONLINE").json().get("accessToken").asString();
        assertThat(stockOf(offerId)).isZero();

        clock.advance(Duration.ofMinutes(9));
        maintenance.expireDue();
        assertThat(buyer.get(ORDERS + "/current", "X-Order-Token", pendingToken).json().get("status").asString())
                .isEqualTo("AWAITING_DEPOSIT");

        clock.advance(Duration.ofMinutes(2));
        maintenance.expireDue();
        ApiClient.Response expired = buyer.get(ORDERS + "/current", "X-Order-Token", pendingToken);
        assertThat(expired.json().get("status").asString()).isEqualTo("EXPIRED");
        assertThat(payment(expired).get("attempts").get(0).get("status").asString()).isEqualTo("EXPIRED");
        assertThat(buyer.get(ORDERS + "/current", "X-Order-Token", idleToken).json().get("status").asString())
                .isEqualTo("EXPIRED");
        assertThat(stockOf(offerId)).isEqualTo(3);

        // Despues del vencimiento no se puede pagar ni aprobar el pendiente.
        assertThat(code(pay(buyer, idleToken, "APPROVED", UUID.randomUUID()))).isEqualTo("INVALID_ORDER_TRANSITION");
        assertThat(code(resolve(buyer, pendingToken, paymentId, "APPROVED"))).isEqualTo("INVALID_ORDER_TRANSITION");
        assertThat(admin.queryForObject("SELECT count(*) FROM order_payment WHERE status = 'APPROVED' AND order_id IN "
                + "(SELECT id FROM customer_order WHERE offer_id = ?::uuid)", Integer.class, offerId)).isZero();
    }

    @Test
    void lazyExpiryAppliesWhenTheBuyerTriesToPayLate() {
        Fixture f = fixture();
        String offerId = offer(f, true, null, null, true);
        ApiClient buyer = buyer();
        String token = order(buyer, f, offerId, 1, "ONLINE").json().get("accessToken").asString();
        clock.advance(Duration.ofMinutes(11));

        ApiClient.Response late = pay(buyer, token, "APPROVED", UUID.randomUUID());
        assertThat(late.status()).isEqualTo(409);
        assertThat(buyer.get(ORDERS + "/current", "X-Order-Token", token).json().get("status").asString())
                .as("el vencimiento queda guardado aunque el pago falle").isEqualTo("EXPIRED");
        assertThat(stockOf(offerId)).isEqualTo(3);
    }
}
