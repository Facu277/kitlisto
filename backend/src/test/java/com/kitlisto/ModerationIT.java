package com.kitlisto;

import com.kitlisto.messaging.ModerationQueries;
import com.kitlisto.orders.OrderMaintenance;
import com.kitlisto.providers.fake.FakeEmailSender;
import com.kitlisto.tenancy.PlatformTransactions;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Denuncias y moderacion (6b): cada parte denuncia solo sus conversaciones con un motivo (sin texto libre), el admin ve
 * metadatos y lee el texto solo mientras la denuncia esta abierta (auditado y limitado por la base), puede cerrar la
 * conversacion para ambas partes y el borrado por plazo se lleva tambien las denuncias.
 */
class ModerationIT extends AbstractOfferIT {

    private static final String ORDERS = "/api/v1/orders";
    private static final String BOOKSTORE_ORDERS = "/api/v1/bookstore/orders";
    private static final String CONVERSATIONS = "/api/v1/conversations";
    private static final String REPORTS = "/api/v1/admin/reports";
    private static final String SECRET_TEXT = "Texto ficticio denunciado 789";
    private static final String BUYER_EMAIL = "comprador-moderacion@example.test";

    @Autowired
    private OrderMaintenance maintenance;
    @Autowired
    private FakeEmailSender email;
    @Autowired
    private PlatformTransactions platform;
    @Autowired
    private ModerationQueries queries;
    @Autowired
    private JdbcClient jdbc;

    private record Placed(String token, String id) {
    }

    private record Admin(UUID id, ApiClient api) {
    }

    // ------------------------------------------------------------------ helpers

    private ApiClient buyer() {
        ApiClient api = client();
        api.fetchCsrf();
        return api;
    }

    private String visibleOffer(Fixture f) {
        String offerId = readyOffer(f);
        assertThat(stock(f.owner(), offerId, 0, 3).status()).isEqualTo(200);
        assertThat(publish(f.owner(), offerId, 2).status()).isEqualTo(200);
        admin.update("UPDATE offer SET valid_from = NULL, valid_until = current_date + 60 WHERE id = ?::uuid", offerId);
        return offerId;
    }

    private Placed place(Fixture f) {
        String json = "{\"offerId\":\"" + visibleOffer(f) + "\",\"storeId\":\"" + f.storeId() + "\",\"quantity\":1,"
                + "\"buyerName\":\"Adulto Ficticio\",\"buyerEmail\":\"" + BUYER_EMAIL + "\",\"buyerPhone\":null,"
                + "\"acceptTerms\":true}";
        ApiClient.Response created = buyer().postJson(ORDERS, json, "Idempotency-Key", UUID.randomUUID().toString());
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String code = created.json().get("order").get("code").asString();
        String id = admin.queryForObject("SELECT id FROM customer_order WHERE code = ? AND tenant_id = ?", UUID.class,
                code, f.store().tenantId()).toString();
        return new Placed(created.json().get("accessToken").asString(), id);
    }

    private static ApiClient.Response buyerPost(ApiClient api, String token, String text) {
        return api.postJson(ORDERS + "/current/messages", "{\"body\":\"" + text + "\"}", "X-Order-Token", token);
    }

    private static String reason(String reason) {
        return "{\"reason\":\"" + reason + "\"}";
    }

    private Admin verifiedAdmin() {
        String address = "admin-mod-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test";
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

    private UUID conversationOfOrder(String orderId) {
        return admin.queryForObject("SELECT id FROM conversation WHERE order_id = ?::uuid", UUID.class, orderId);
    }

    private JsonNode findReport(Admin a, String reportId) {
        for (JsonNode item : a.api().get(REPORTS + "?size=100").json().get("items")) {
            if (item.get("id").asString().equals(reportId)) {
                return item;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ pruebas

    @Test
    void partiesReportTheirOrderConversationAndTheAdminReadsTheTextOnlyWhileTheReportIsOpen() {
        Fixture f = fixture();
        Placed p = place(f);
        ApiClient buyer = buyer();
        ApiClient staff = loggedIn(f.store().staff().email());
        String buyerReport = ORDERS + "/current/messages/report";
        String bookstoreReport = BOOKSTORE_ORDERS + "/" + p.id() + "/messages/report";

        ApiClient.Response empty = buyer.postJson(buyerReport, reason("ACOSO"), "X-Order-Token", p.token());
        assertThat(empty.status()).isEqualTo(409);
        assertThat(code(empty)).isEqualTo("CONVERSATION_EMPTY");

        assertThat(buyerPost(buyer, p.token(), SECRET_TEXT).status()).isEqualTo(201);
        assertThat(f.owner().postJson(BOOKSTORE_ORDERS + "/" + p.id() + "/messages", "{\"body\":\"Respuesta ficticia\"}")
                .status()).isEqualTo(201);

        // Validacion: motivo de la lista, sin texto libre, enlace valido, CSRF.
        assertThat(buyer.postJson(buyerReport, reason("INVENTADO"), "X-Order-Token", p.token()).status()).isEqualTo(400);
        assertThat(buyer.postJson(buyerReport, "{\"reason\":\"ACOSO\",\"detail\":\"texto libre\"}", "X-Order-Token",
                p.token()).status()).isEqualTo(400);
        assertThat(buyer.postJson(buyerReport, reason("ACOSO"), "X-Order-Token", "A".repeat(43)).status())
                .isEqualTo(404);
        assertThat(client().postJsonWithoutCsrf(buyerReport, reason("ACOSO"), "X-Order-Token", p.token()).status())
                .isEqualTo(403);

        email.clear();
        ApiClient.Response first = buyer.postJson(buyerReport, reason("ACOSO"), "X-Order-Token", p.token());
        assertThat(first.status()).as(first.body()).isEqualTo(201);
        String reportId = first.json().get("id").asString();
        ApiClient.Response again = buyer.postJson(buyerReport, reason("SPAM"), "X-Order-Token", p.token());
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.json().get("id").asString()).isEqualTo(reportId);
        assertThat(again.json().get("replayed").asBoolean()).isTrue();
        assertThat(staff.postJson(bookstoreReport, reason("FRAUDE")).status()).as("el STAFF tambien denuncia")
                .isEqualTo(201);
        assertThat(fixture().owner().postJson(bookstoreReport, reason("FRAUDE")).status()).as("otra libreria")
                .isEqualTo(404);
        assertThat(email.outbox()).as("la otra parte no recibe avisos de la denuncia").isEmpty();
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'CONVERSATION_REPORTED' "
                + "AND tenant_id = ?", Integer.class, f.store().tenantId())).isEqualTo(2);

        // Areas separadas: una cuenta de libreria no entra a la moderacion.
        assertThat(f.owner().get(REPORTS).status()).isEqualTo(403);
        assertThat(client().get(REPORTS).status()).isEqualTo(401);

        Admin a = verifiedAdmin();
        JsonNode row = findReport(a, reportId);
        assertThat(row).isNotNull();
        assertThat(row.get("kind").asString()).isEqualTo("ORDER");
        assertThat(row.get("reporter").asString()).isEqualTo("BUYER");
        assertThat(row.get("reason").asString()).isEqualTo("ACOSO");
        assertThat(row.get("accountId").asString()).isEqualTo(f.store().tenantId().toString());
        assertThat(row.get("openReportsOnConversation").asInt()).isEqualTo(2);
        String listing = a.api().get(REPORTS + "?status=OPEN&size=100").body();
        assertThat(listing).doesNotContain(SECRET_TEXT).doesNotContain(BUYER_EMAIL).doesNotContain("Adulto Ficticio");
        assertThat(a.api().get(REPORTS + "/" + reportId).body()).doesNotContain(SECRET_TEXT);
        assertThat(a.api().get(REPORTS + "?status=CERRADA").status()).isEqualTo(400);

        ApiClient.Response read = a.api().postJson(REPORTS + "/" + reportId + "/messages", null);
        assertThat(read.status()).as(read.body()).isEqualTo(200);
        assertThat(read.json().get("messages")).hasSize(2);
        assertThat(read.body()).contains(SECRET_TEXT).doesNotContain(BUYER_EMAIL);
        assertThat(read.header("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'ADMIN_REPORT_MESSAGES_READ' "
                + "AND actor_user_id = ? AND tenant_id = ?", Integer.class, a.id(), f.store().tenantId())).isEqualTo(1);
        assertThat(admin.queryForObject("SELECT metadata::text FROM audit_log WHERE action = 'ADMIN_REPORT_MESSAGES_READ' "
                + "AND actor_user_id = ?", String.class, a.id())).doesNotContain(SECRET_TEXT);

        // Desestimar resuelve las dos denuncias; el admin deja de leer el texto y la conversacion sigue abierta.
        ApiClient.Response resolved = a.api().postJson(REPORTS + "/" + reportId + "/resolve",
                "{\"outcome\":\"DISMISSED\",\"note\":\"Sin elementos\",\"closeConversation\":false}");
        assertThat(resolved.status()).as(resolved.body()).isEqualTo(200);
        assertThat(resolved.json().get("status").asString()).isEqualTo("DISMISSED");
        assertThat(resolved.json().get("openReportsOnConversation").asInt()).isZero();
        ApiClient.Response late = a.api().postJson(REPORTS + "/" + reportId + "/messages", null);
        assertThat(late.status()).isEqualTo(409);
        assertThat(code(late)).isEqualTo("REPORT_NOT_OPEN");
        assertThat(code(a.api().postJson(REPORTS + "/" + reportId + "/resolve",
                "{\"outcome\":\"ACTION_TAKEN\",\"closeConversation\":true}"))).isEqualTo("REPORT_NOT_OPEN");
        assertThat(buyerPost(buyer, p.token(), "Sigo escribiendo").status()).isEqualTo(201);

        // La base, no solo el servicio: sin denuncia abierta el modo admin no ve ningun mensaje.
        UUID conversation = conversationOfOrder(p.id());
        assertThat(platform.readAsPlatformAdmin(a.id(), () -> queries.messages(conversation))).isEmpty();
    }

    @Test
    void theAdminOnlySeesReportedConversationsAndCanOnlyCloseThem() {
        Fixture f = fixture();
        Placed reported = place(f);
        Placed untouched = place(f);
        ApiClient buyer = buyer();
        assertThat(buyerPost(buyer, reported.token(), SECRET_TEXT).status()).isEqualTo(201);
        assertThat(buyerPost(buyer, untouched.token(), "Mensaje sin denuncia").status()).isEqualTo(201);
        assertThat(buyer.postJson(ORDERS + "/current/messages/report", reason("SPAM"), "X-Order-Token",
                reported.token()).status()).isEqualTo(201);
        Admin a = verifiedAdmin();
        UUID reportedConversation = conversationOfOrder(reported.id());
        UUID otherConversation = conversationOfOrder(untouched.id());

        assertThat(platform.readAsPlatformAdmin(a.id(), () -> queries.messages(otherConversation))).isEmpty();
        assertThat(platform.readAsPlatformAdmin(a.id(), () -> queries.messages(reportedConversation))).hasSize(1);
        assertThat(platform.readAsPlatformAdmin(a.id(), () -> jdbc.sql("SELECT count(*) FROM conversation WHERE id = ?")
                .param(otherConversation).query(Integer.class).single())).isZero();
        assertThat(platform.readAsPlatformAdmin(a.id(), () -> jdbc.sql("SELECT count(*) FROM customer_order")
                .query(Integer.class).single())).as("ni pedidos").isZero();
        // Solo puede cerrar: tocar otra columna lo rechaza el trigger.
        assertThatThrownBy(() -> platform.asPlatformAdmin(a.id(), () -> jdbc.sql(
                        "UPDATE conversation SET buyer_read_seq = 999 WHERE id = ?").param(reportedConversation).update()))
                .rootCause().hasMessageContaining("solo puede cerrar");
        assertThat(platform.asPlatformAdmin(a.id(), () -> jdbc.sql(
                "UPDATE conversation SET moderation_closed_at = now() WHERE id = ?").param(otherConversation).update()))
                .as("sin denuncia no hay nada que cerrar").isZero();
        // Sin modo admin (usuario comun) la politica no abre nada.
        assertThat(platform.readAsPlatformAdmin(f.store().owner().id(), () -> queries.messages(reportedConversation)))
                .isEmpty();
    }

    @Test
    void closingAReportedInquiryBlocksBothSidesButKeepsTheHistoryVisible() {
        Fixture f = fixture();
        ApiClient buyer = buyer();
        ApiClient.Response asked = buyer.postJson(CONVERSATIONS, "{\"offerId\":\"" + visibleOffer(f)
                + "\",\"buyerName\":\"Adulto Ficticio\",\"buyerEmail\":\"" + BUYER_EMAIL + "\",\"body\":\""
                + SECRET_TEXT + "\",\"acceptTerms\":true}", "Idempotency-Key", UUID.randomUUID().toString());
        assertThat(asked.status()).as(asked.body()).isEqualTo(201);
        String token = asked.json().get("accessToken").asString();
        String inquiryId = asked.json().get("inquiry").get("id").asString();

        ApiClient.Response report = f.owner().postJson("/api/v1/bookstore/inquiries/" + inquiryId + "/report",
                reason("CONTENIDO_INAPROPIADO"));
        assertThat(report.status()).as(report.body()).isEqualTo(201);
        assertThat(buyer.postJson(CONVERSATIONS + "/current/report", reason("OTRO"), "X-Conversation-Token", token)
                .status()).isEqualTo(201);
        Admin a = verifiedAdmin();
        JsonNode row = findReport(a, report.json().get("id").asString());
        assertThat(row.get("kind").asString()).isEqualTo("INQUIRY");
        assertThat(row.get("offerTitle").isNull()).isFalse();

        ApiClient.Response resolved = a.api().postJson(REPORTS + "/" + row.get("id").asString() + "/resolve",
                "{\"outcome\":\"ACTION_TAKEN\",\"closeConversation\":true}");
        assertThat(resolved.status()).as(resolved.body()).isEqualTo(200);
        assertThat(resolved.json().get("moderationClosedAt").isNull()).isFalse();
        assertThat(admin.queryForObject("SELECT metadata->>'conversation_closed' FROM audit_log "
                + "WHERE action = 'ADMIN_REPORT_RESOLVED' AND actor_user_id = ?", String.class, a.id())).isEqualTo("true");

        ApiClient.Response buyerLate = buyer.postJson(CONVERSATIONS + "/current/messages", "{\"body\":\"Hola\"}",
                "X-Conversation-Token", token);
        assertThat(buyerLate.status()).isEqualTo(409);
        assertThat(code(buyerLate)).isEqualTo("CONVERSATION_CLOSED");
        assertThat(code(f.owner().postJson("/api/v1/bookstore/inquiries/" + inquiryId + "/messages",
                "{\"body\":\"Hola\"}"))).isEqualTo("CONVERSATION_CLOSED");
        JsonNode seen = buyer.get(CONVERSATIONS + "/current", "X-Conversation-Token", token).json();
        assertThat(seen.get("moderationClosed").asBoolean()).isTrue();
        assertThat(seen.get("writable").asBoolean()).isFalse();
        assertThat(seen.get("messages")).hasSize(1);
        assertThat(f.owner().get("/api/v1/bookstore/inquiries/" + inquiryId).json().get("moderationClosed").asBoolean())
                .isTrue();
    }

    @Test
    void closingAReportedOrderConversationBlocksBothSides() {
        Fixture f = fixture();
        Placed p = place(f);
        ApiClient buyer = buyer();
        assertThat(buyerPost(buyer, p.token(), SECRET_TEXT).status()).isEqualTo(201);
        String id = f.owner().postJson(BOOKSTORE_ORDERS + "/" + p.id() + "/messages/report", reason("ACOSO"))
                .json().get("id").asString();
        Admin a = verifiedAdmin();
        assertThat(a.api().postJson(REPORTS + "/" + id + "/resolve",
                "{\"outcome\":\"ACTION_TAKEN\",\"note\":\"Cierre por prueba\",\"closeConversation\":true}").status())
                .isEqualTo(200);

        assertThat(code(buyerPost(buyer, p.token(), "Otra vez"))).isEqualTo("CONVERSATION_CLOSED");
        assertThat(code(f.owner().postJson(BOOKSTORE_ORDERS + "/" + p.id() + "/messages", "{\"body\":\"x\"}")))
                .isEqualTo("CONVERSATION_CLOSED");
        JsonNode thread = f.owner().get(BOOKSTORE_ORDERS + "/" + p.id() + "/messages").json();
        assertThat(thread.get("moderationClosed").asBoolean()).isTrue();
        assertThat(thread.get("writable").asBoolean()).isFalse();
        assertThat(thread.get("messages")).hasSize(1);
        // El cierre por moderacion no se revierte (el trigger corre incluso para el superusuario de pruebas).
        assertThatThrownBy(() -> admin.update("UPDATE conversation SET moderation_closed_at = NULL WHERE order_id = ?::uuid",
                p.id())).rootCause().hasMessageContaining("no se revierte");
    }

    @Test
    void anonymizingTheOrderAlsoDeletesItsReports() {
        Fixture f = fixture();
        Placed p = place(f);
        ApiClient buyer = buyer();
        assertThat(buyerPost(buyer, p.token(), SECRET_TEXT).status()).isEqualTo(201);
        assertThat(buyer.postJson(ORDERS + "/current/messages/report", reason("FRAUDE"), "X-Order-Token", p.token())
                .status()).isEqualTo(201);
        assertThat(buyer.postJson(ORDERS + "/current/cancel", null, "X-Order-Token", p.token()).status()).isEqualTo(200);
        admin.update("UPDATE customer_order SET closed_at = closed_at - interval '400 days' WHERE id = ?::uuid", p.id());

        assertThat(maintenance.anonymizeDue()).isGreaterThanOrEqualTo(1);
        assertThat(admin.queryForObject("SELECT count(*) FROM conversation_report r WHERE r.tenant_id = ?",
                Integer.class, f.store().tenantId())).isZero();
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'CONVERSATION_REPORTED' "
                + "AND tenant_id = ?", Integer.class, f.store().tenantId())).as("la auditoria conserva metadatos")
                .isEqualTo(1);
    }
}
