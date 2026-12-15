package com.kitlisto;

import com.kitlisto.tenancy.RlsSession;
import com.kitlisto.tenancy.TenantPlan;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Planes simulados (6c): BASICO admite 5 ofertas visibles y no tiene pago online; PRO sin limite y con pago online.
 * Solo el admin cambia el plan (auditado). La comision simulada se fija en cada pago online aprobado y los
 * reembolsados no cuentan. Nada se cobra.
 */
class PlansIT extends AbstractOfferIT {

    private static final String OFFERS = "/api/v1/bookstore/offers";
    private static final String ORDERS = "/api/v1/orders";
    private static final String BUYER_EMAIL = "comprador-planes@example.test";

    @Autowired
    private RlsSession rls;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcClient jdbc;

    private record Admin(UUID id, ApiClient api) {
    }

    // ------------------------------------------------------------------ helpers

    private String published(Fixture f) {
        String id = readyOffer(f);
        assertThat(stock(f.owner(), id, 0, 3).status()).isEqualTo(200);
        ApiClient.Response r = publish(f.owner(), id, 2);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return id;
    }

    private String visible(Fixture f) {
        String id = published(f);
        admin.update("UPDATE offer SET valid_from = NULL, valid_until = current_date + 60 WHERE id = ?::uuid", id);
        return id;
    }

    private ApiClient buyer() {
        ApiClient api = client();
        api.fetchCsrf();
        return api;
    }

    private ApiClient.Response order(Fixture f, String offerId, String method) {
        String json = "{\"offerId\":\"" + offerId + "\",\"storeId\":\"" + f.storeId() + "\",\"quantity\":1,"
                + "\"paymentMethod\":\"" + method + "\",\"buyerName\":\"Adulto Ficticio\",\"buyerEmail\":\""
                + BUYER_EMAIL + "\",\"buyerPhone\":null,\"acceptTerms\":true}";
        return buyer().postJson(ORDERS, json, "Idempotency-Key", UUID.randomUUID().toString());
    }

    private Admin verifiedAdmin() {
        String address = "admin-plan-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test";
        UUID id = UUID.randomUUID();
        admin.update("INSERT INTO app_user (id, email, password_hash, display_name, status, platform_role, data_origin) "
                        + "VALUES (?, ?, ?, 'Admin de prueba', 'ACTIVE', 'PLATFORM_ADMIN', 'synthetic')",
                id, address, passwordEncoder.encode(TestData.PASSWORD));
        ApiClient api = client();
        assertThat(api.login(address, TestData.PASSWORD).status()).isEqualTo(200);
        byte[] secret = base32Decode(api.postJson("/api/v1/auth/mfa/setup", null).json().get("secret").asString());
        long step = Math.floorDiv(clock.instant().getEpochSecond(), 30);
        assertThat(api.postJson("/api/v1/auth/mfa/confirm", "{\"code\":\"" + totp(secret, step) + "\"}").status())
                .isEqualTo(200);
        return new Admin(id, api);
    }

    private static String totp(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24) | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8) | (hash[offset + 3] & 0xff);
            return String.format("%06d", binary % 1_000_000);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static byte[] base32Decode(String text) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int buffer = 0;
        int bits = 0;
        for (char c : text.toCharArray()) {
            buffer = (buffer << 5) | alphabet.indexOf(c);
            bits += 5;
            if (bits >= 8) {
                out.write((buffer >> (bits - 8)) & 0xff);
                bits -= 8;
            }
        }
        return out.toByteArray();
    }

    private static String planChange(String plan, String reason) {
        return "{\"plan\":\"" + plan + "\",\"reason\":\"" + reason + "\"}";
    }

    // ------------------------------------------------------------------ pruebas

    @Test
    void basicAllowsFiveVisibleOffersAndTheDatabaseEnforcesTheSameLimit() {
        assertThat(TenantPlan.BASICO.maxVisibleOffers()).as("coincide con el trigger de V17").isEqualTo(5);
        Fixture f = fixture();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add(published(f));
        }
        String sixth = readyOffer(f);
        ApiClient.Response blocked = publish(f.owner(), sixth, 2);
        assertThat(blocked.status()).isEqualTo(409);
        assertThat(code(blocked)).isEqualTo("PLAN_LIMIT_REACHED");
        assertThat(blocked.json().get("limit").asInt()).isEqualTo(5);

        JsonNode summary = f.owner().get("/api/v1/bookstore/plan").json();
        assertThat(summary.get("usage").get("plan").asString()).isEqualTo("BASICO");
        assertThat(summary.get("usage").get("visibleOffers").asInt()).isEqualTo(5);
        assertThat(summary.get("usage").get("limit").asInt()).isEqualTo(5);
        assertThat(summary.get("onlinePayments").asBoolean()).isFalse();
        assertThat(loggedIn(f.store().staff().email()).get("/api/v1/bookstore/plan").status()).as("solo el OWNER")
                .isEqualTo(403);

        // Respaldo en la base: aunque se saltee el servicio, no entra una sexta visible.
        assertThatThrownBy(() -> admin.update("UPDATE offer SET status = 'PUBLISHED', published_at = now() "
                + "WHERE id = ?::uuid", sixth)).rootCause().hasMessageContaining("plan_limit_reached");

        // Pausar una libera el lugar; vuelve a publicarse la sexta.
        assertThat(action(f.owner(), ids.get(0), "pause").status()).isEqualTo(200);
        assertThat(publish(f.owner(), sixth, 2).status()).isEqualTo(200);
        // Una pausada no se vuelve a publicar con el cupo completo.
        JsonNode paused = f.owner().get(OFFERS + "/" + ids.get(0)).json();
        assertThat(code(publish(f.owner(), ids.get(0), paused.get("offer").get("revision").asInt())))
                .isEqualTo("PLAN_LIMIT_REACHED");
    }

    @Test
    void twoSimultaneousPublicationsCannotExceedTheLimit() throws Exception {
        Fixture f = fixture();
        for (int i = 0; i < 4; i++) {
            published(f);
        }
        String a = readyOffer(f);
        String b = readyOffer(f);
        CountDownLatch start = new CountDownLatch(1);
        CompletableFuture<Integer> first = CompletableFuture.supplyAsync(() -> {
            await(start);
            return publish(f.owner(), a, 2).status();
        });
        CompletableFuture<Integer> second = CompletableFuture.supplyAsync(() -> {
            await(start);
            return publish(f.owner(), b, 2).status();
        });
        start.countDown();
        assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 409);
        assertThat(admin.queryForObject("SELECT count(*) FROM offer WHERE tenant_id = ? "
                + "AND status IN ('PUBLISHED', 'OUT_OF_STOCK')", Integer.class, f.store().tenantId())).isEqualTo(5);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void onlinePaymentIsOnlyForProBookstores() {
        Fixture f = fixture();
        String draft = readyOffer(f);
        ApiClient.Response enable = f.owner().putJson(OFFERS + "/" + draft,
                settings(2, "\"2000.00\"", f.storeId(), "null", "\"2027-03-31\"").replace("\"payOnline\":false",
                        "\"payOnline\":true"));
        assertThat(enable.status()).isEqualTo(409);
        assertThat(code(enable)).isEqualTo("PLAN_FEATURE_UNAVAILABLE");

        // Una oferta que ya tenia pago online (por ejemplo de cuando era PRO) no se publica asi en BASICO.
        admin.update("UPDATE offer SET pay_online = true WHERE id = ?::uuid", draft);
        assertThat(missing(f.owner().get(OFFERS + "/" + draft).json())).contains("ONLINE_NOT_IN_PLAN");

        String live = visible(f);
        admin.update("UPDATE offer SET pay_online = true WHERE id = ?::uuid", live);
        ApiClient.Response online = order(f, live, "ONLINE");
        assertThat(online.status()).isEqualTo(409);
        assertThat(code(online)).isEqualTo("PLAN_FEATURE_UNAVAILABLE");
        assertThat(order(f, live, "PAY_AT_STORE").status()).isEqualTo(201);

        // La app, fijada al tenant, no puede cambiarse el plan (solo el admin de plataforma).
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            rls.bindTenant(f.store().tenantId(), f.store().owner().id());
            jdbc.sql("UPDATE tenant SET plan = 'PRO' WHERE id = ?").param(f.store().tenantId()).update();
        })).rootCause().hasMessageContaining("solo lo cambia un admin");
    }

    @Test
    void theAdminChangesThePlanAndCommissionIsFixedOnApprovedOnlinePaymentsOnly() {
        Fixture f = fixture();
        Admin a = verifiedAdmin();
        String tenants = "/api/v1/admin/tenants/" + f.store().tenantId();

        assertThat(a.api().get(tenants).json().get("tenant").get("plan").asString()).isEqualTo("BASICO");
        assertThat(code(a.api().postJson(tenants + "/plan", planChange("BASICO", "PEDIDO_DEL_TITULAR"))))
                .as("mismo plan").isEqualTo("INVALID_TENANT_TRANSITION");
        assertThat(code(a.api().postJson("/api/v1/admin/tenants/" + f.institution().tenantId() + "/plan",
                planChange("PRO", "PEDIDO_DEL_TITULAR")))).as("institucion").isEqualTo("INVALID_TENANT_TRANSITION");
        assertThat(a.api().postJson(tenants + "/plan", "{\"plan\":\"PRO\",\"reason\":\"OTRO\"}").status())
                .as("OTRO exige nota").isEqualTo(400);
        assertThat(f.owner().postJson(tenants + "/plan", planChange("PRO", "PEDIDO_DEL_TITULAR")).status())
                .isEqualTo(403);
        ApiClient.Response changed = a.api().postJson(tenants + "/plan", planChange("PRO", "PEDIDO_DEL_TITULAR"));
        assertThat(changed.status()).as(changed.body()).isEqualTo(200);
        assertThat(changed.json().get("tenant").get("plan").asString()).isEqualTo("PRO");
        assertThat(admin.queryForObject("SELECT metadata->>'to' FROM audit_log WHERE action = 'ADMIN_TENANT_PLAN_CHANGED' "
                + "AND tenant_id = ? AND actor_user_id = ?", String.class, f.store().tenantId(), a.id())).isEqualTo("PRO");

        // Pago online aprobado: comision fijada con la tasa del momento (3%).
        String live = visible(f);
        admin.update("UPDATE offer SET pay_online = true WHERE id = ?::uuid", live);
        ApiClient.Response created = order(f, live, "ONLINE");
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String token = created.json().get("accessToken").asString();
        ApiClient buyer = buyer();
        assertThat(buyer.postJson(ORDERS + "/current/payments", "{\"outcome\":\"APPROVED\"}", "X-Order-Token", token,
                "Idempotency-Key", UUID.randomUUID().toString()).status()).isEqualTo(200);
        assertThat(admin.queryForObject("SELECT commission_rate FROM order_payment WHERE tenant_id = ? AND kind = 'ONLINE'",
                BigDecimal.class, f.store().tenantId())).isEqualByComparingTo("3.00");
        assertThat(admin.queryForObject("SELECT commission_amount FROM order_payment WHERE tenant_id = ?",
                BigDecimal.class, f.store().tenantId())).isEqualByComparingTo("60.00");
        // Una sena aprobada no genera comision.
        admin.update("UPDATE offer SET deposit_type = 'PERCENT', deposit_value = 20 WHERE id = ?::uuid", live);
        String depositToken = order(f, live, "DEPOSIT").json().get("accessToken").asString();
        assertThat(buyer.postJson(ORDERS + "/current/payments", "{\"outcome\":\"APPROVED\"}", "X-Order-Token",
                depositToken, "Idempotency-Key", UUID.randomUUID().toString()).status()).isEqualTo(200);
        assertThat(admin.queryForObject("SELECT count(*) FROM order_payment WHERE tenant_id = ? "
                + "AND commission_rate IS NOT NULL", Integer.class, f.store().tenantId())).isEqualTo(1);

        JsonNode summary = f.owner().get("/api/v1/bookstore/plan").json();
        assertThat(summary.get("commission").get("payments").asInt()).isEqualTo(1);
        assertThat(summary.get("commission").get("commission").asString()).isEqualTo("60.00");
        assertThat(summary.get("commissionPercent").asString()).isEqualTo("3.00");
        assertThat(fixture().owner().get("/api/v1/bookstore/plan").json().get("commission").get("payments").asInt())
                .as("otra libreria no ve la comision ajena").isZero();

        ApiClient.Response report = a.api().get("/api/v1/admin/commissions");
        assertThat(report.status()).as(report.body()).isEqualTo(200);
        JsonNode row = null;
        for (JsonNode item : report.json().get("accounts")) {
            if (item.get("accountId").asString().equals(f.store().tenantId().toString())) {
                row = item;
            }
        }
        assertThat(row).isNotNull();
        assertThat(row.get("payments").asInt()).isEqualTo(1);
        assertThat(row.get("collected").asString()).isEqualTo("2000.00");
        assertThat(row.get("commission").asString()).isEqualTo("60.00");
        assertThat(report.body()).doesNotContain(BUYER_EMAIL).doesNotContain("Adulto Ficticio");
        assertThat(a.api().get("/api/v1/admin/commissions?month=2026-13").status()).isEqualTo(400);

        // Reembolso: deja de contar.
        String orderId = admin.queryForObject("SELECT order_id FROM order_payment WHERE tenant_id = ? AND kind = 'ONLINE'",
                UUID.class, f.store().tenantId()).toString();
        assertThat(f.owner().postJson("/api/v1/bookstore/orders/" + orderId + "/reject", "{\"reason\":null}").status())
                .isEqualTo(200);
        assertThat(f.owner().get("/api/v1/bookstore/plan").json().get("commission").get("payments").asInt()).isZero();

        // Volver a BASICO: las ofertas publicadas siguen, pero el pago online se corta para pedidos nuevos.
        assertThat(a.api().postJson(tenants + "/plan", planChange("BASICO", "PEDIDO_DEL_TITULAR")).status())
                .isEqualTo(200);
        assertThat(admin.queryForObject("SELECT status FROM offer WHERE id = ?::uuid", String.class, live))
                .isEqualTo("PUBLISHED");
        assertThat(code(order(f, live, "ONLINE"))).isEqualTo("PLAN_FEATURE_UNAVAILABLE");
    }

    @Test
    void downgradingKeepsTheOffersAlreadyPublishedButBlocksNewOnes() {
        Fixture f = fixture();
        admin.update("UPDATE tenant SET plan = 'PRO' WHERE id = ?", f.store().tenantId());
        for (int i = 0; i < 6; i++) {
            published(f);
        }
        String extra = readyOffer(f);
        admin.update("UPDATE tenant SET plan = 'BASICO' WHERE id = ?", f.store().tenantId());
        assertThat(admin.queryForObject("SELECT count(*) FROM offer WHERE tenant_id = ? AND status = 'PUBLISHED'",
                Integer.class, f.store().tenantId())).isEqualTo(6);
        assertThat(code(publish(f.owner(), extra, 2))).isEqualTo("PLAN_LIMIT_REACHED");
        assertThat(f.owner().get("/api/v1/bookstore/plan").json().get("usage").get("visibleOffers").asInt())
                .isEqualTo(6);
    }
}
