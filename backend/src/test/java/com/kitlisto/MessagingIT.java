package com.kitlisto;

import com.kitlisto.orders.OrderMaintenance;
import com.kitlisto.providers.EmailSender;
import com.kitlisto.providers.fake.FakeEmailSender;
import com.kitlisto.testsupport.ApiClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Mensajeria del pedido (Fase 5c): solo participantes, aislamiento entre librerias, plazo de 30 dias tras cerrar,
 * avisos por email simulado sin el texto (y con limite), borrado al anonimizar, reenvio del enlace y WhatsApp.
 */
class MessagingIT extends AbstractOfferIT {

    private static final String ORDERS = "/api/v1/orders";
    private static final String BOOKSTORE_ORDERS = "/api/v1/bookstore/orders";
    private static final String SECRET_TEXT = "Texto ficticio que nunca debe salir por email 123";

    @Autowired
    private OrderMaintenance maintenance;
    @Autowired
    private FakeEmailSender email;

    private record Placed(String token, String code, String id) {
    }

    private ApiClient buyer() {
        ApiClient api = client();
        api.fetchCsrf();
        return api;
    }

    private Placed place(Fixture f, String phone) {
        String offerId = readyOffer(f);
        assertThat(stock(f.owner(), offerId, 0, 3).status()).isEqualTo(200);
        assertThat(publish(f.owner(), offerId, 2).status()).isEqualTo(200);
        admin.update("UPDATE offer SET valid_from = NULL, valid_until = current_date + 60 WHERE id = ?::uuid", offerId);
        String json = "{\"offerId\":\"" + offerId + "\",\"storeId\":\"" + f.storeId() + "\",\"quantity\":1,"
                + "\"buyerName\":\"Adulto Ficticio\",\"buyerEmail\":\"comprador@example.test\",\"buyerPhone\":"
                + (phone == null ? "null" : "\"" + phone + "\"") + ",\"acceptTerms\":true}";
        ApiClient.Response created = buyer().postJson(ORDERS, json, "Idempotency-Key", UUID.randomUUID().toString());
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String code = created.json().get("order").get("code").asString();
        String id = admin.queryForObject("SELECT id FROM customer_order WHERE code = ? AND tenant_id = ?", UUID.class,
                code, f.store().tenantId()).toString();
        return new Placed(created.json().get("accessToken").asString(), code, id);
    }

    private static ApiClient.Response buyerPost(ApiClient api, String token, String text) {
        return api.postJson(ORDERS + "/current/messages", "{\"body\":\"" + text + "\"}", "X-Order-Token", token);
    }

    private static ApiClient.Response buyerThread(ApiClient api, String token) {
        return api.get(ORDERS + "/current/messages", "X-Order-Token", token);
    }

    private List<FakeEmailSender.OutboxEntry> mails(String recipient, EmailSender.Template template) {
        return email.outbox().stream()
                .filter(e -> e.recipient().equals(recipient) && e.subject().equals(template.subject())).toList();
    }

    @Test
    void buyerAndBookstoreTalkWithUnreadCountsAndThrottledEmailsWithoutTheText() {
        Fixture f = fixture();
        Placed p = place(f, null);
        String owner = f.store().owner().email();
        email.clear();
        ApiClient buyer = buyer();

        assertThat(buyerThread(buyer, p.token()).json().get("messages")).isEmpty();
        ApiClient.Response posted = buyerPost(buyer, p.token(), SECRET_TEXT);
        assertThat(posted.status()).as(posted.body()).isEqualTo(201);
        assertThat(posted.json().get("author").asString()).isEqualTo("BUYER");
        assertThat(buyerPost(buyer, p.token(), "Segundo mensaje").status()).isEqualTo(201);

        // La libreria (OWNER y STAFF) ve los mensajes y los no leidos.
        JsonNode unread = f.owner().get("/api/v1/bookstore/messages/unread").json();
        assertThat(unread.get("total").asInt()).isEqualTo(2);
        assertThat(unread.get("orders").get(0).get("orderId").asString()).isEqualTo(p.id());
        ApiClient staff = loggedIn(f.store().staff().email());
        JsonNode thread = staff.get(BOOKSTORE_ORDERS + "/" + p.id() + "/messages").json();
        assertThat(thread.get("messages")).hasSize(2);
        assertThat(thread.get("unread").asInt()).isEqualTo(2);
        assertThat(thread.get("orderCode").asString()).isEqualTo(p.code());
        assertThat(staff.postJson(BOOKSTORE_ORDERS + "/" + p.id() + "/messages/read", null).status()).isEqualTo(204);
        assertThat(f.owner().get("/api/v1/bookstore/messages/unread").json().get("total").asInt()).isZero();

        ApiClient.Response reply = staff.postJson(BOOKSTORE_ORDERS + "/" + p.id() + "/messages",
                "{\"body\":\"Respuesta ficticia\\ncon salto de linea\"}");
        assertThat(reply.status()).as(reply.body()).isEqualTo(201);
        JsonNode buyerView = buyerThread(buyer, p.token()).json();
        assertThat(buyerView.get("messages")).hasSize(3);
        assertThat(buyerView.get("messages").get(2).get("author").asString()).isEqualTo("BOOKSTORE");
        assertThat(buyerView.get("messages").get(2).get("body").asString()).contains("\n");
        assertThat(buyerView.get("unread").asInt()).isOne();
        assertThat(buyerView.get("writable").asBoolean()).isTrue();
        assertThat(buyer.postJson(ORDERS + "/current/messages/read", null, "X-Order-Token", p.token()).status())
                .isEqualTo(204);
        assertThat(buyerThread(buyer, p.token()).json().get("unread").asInt()).isZero();

        // Avisos: uno por destinatario dentro de 15 minutos, sin el texto ni el enlace.
        assertThat(mails(owner, EmailSender.Template.NEW_MESSAGE_ACTIVITY)).hasSize(1)
                .allSatisfy(e -> assertThat(e.actionUrl()).isEqualTo("/orders/" + p.id()));
        assertThat(mails("comprador@example.test", EmailSender.Template.NEW_MESSAGE_ACTIVITY)).hasSize(1)
                .allSatisfy(e -> assertThat(e.actionUrl()).isEqualTo("/kits/pedido"));
        assertThat(email.outbox()).noneMatch(e -> (e.subject() + e.text() + e.actionUrl()).contains("ficticio")
                || (e.subject() + e.text() + e.actionUrl()).contains(p.token()));
        clock.advance(Duration.ofMinutes(16));
        assertThat(buyerPost(buyer, p.token(), "Tercer mensaje").status()).isEqualTo(201);
        assertThat(mails(owner, EmailSender.Template.NEW_MESSAGE_ACTIVITY)).hasSize(2);

        // Auditoria: autor, nunca el texto.
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'MESSAGE_POSTED' AND "
                + "entity_id = ?::uuid AND metadata::text NOT LIKE '%ficticio%'", Integer.class, p.id())).isEqualTo(4);
    }

    @Test
    void onlyParticipantsSeeAndWriteAndInvalidMessagesAreRejected() {
        Fixture f = fixture();
        Placed p = place(f, null);
        ApiClient buyer = buyer();

        assertThat(buyerThread(client(), "A".repeat(43)).status()).isEqualTo(404);
        assertThat(buyerThread(client(), "corto").status()).isEqualTo(404);
        assertThat(buyerPost(buyer, "A".repeat(43), "Hola").status()).isEqualTo(404);
        assertThat(client().postJsonWithoutCsrf(ORDERS + "/current/messages", "{\"body\":\"Hola\"}", "X-Order-Token",
                p.token()).status()).isEqualTo(403);
        assertThat(buyerPost(buyer, p.token(), " ").status()).isEqualTo(400);
        assertThat(buyerPost(buyer, p.token(), "x".repeat(1001)).status()).isEqualTo(400);
        assertThat(buyerPost(buyer, p.token(), "con \\u0007 control").status()).isEqualTo(400);
        assertThat(buyer.postJson(ORDERS + "/current/messages", "{\"body\":\"Hola\",\"author\":\"BOOKSTORE\"}",
                "X-Order-Token", p.token()).status()).as("propiedad desconocida").isEqualTo(400);
        assertThat(client().get(BOOKSTORE_ORDERS + "/" + p.id() + "/messages").status()).isEqualTo(401);

        // Otra libreria: 404 (RLS), y no ve no leidos ajenos.
        assertThat(buyerPost(buyer, p.token(), "Hola").status()).isEqualTo(201);
        Fixture other = fixture();
        assertThat(other.owner().get(BOOKSTORE_ORDERS + "/" + p.id() + "/messages").status()).isEqualTo(404);
        assertThat(other.owner().postJson(BOOKSTORE_ORDERS + "/" + p.id() + "/messages", "{\"body\":\"x\"}").status())
                .isEqualTo(404);
        assertThat(other.owner().get("/api/v1/bookstore/messages/unread").json().get("total").asInt()).isZero();
    }

    @Test
    void conversationClosesThirtyDaysAfterTheOrderClosesAndIsDeletedOnAnonymization() {
        Fixture f = fixture();
        Placed p = place(f, null);
        ApiClient buyer = buyer();
        assertThat(buyerPost(buyer, p.token(), "Antes de cancelar").status()).isEqualTo(201);
        email.clear();
        assertThat(buyer.postJson(ORDERS + "/current/cancel", null, "X-Order-Token", p.token()).status()).isEqualTo(200);
        assertThat(email.outbox()).as("cancelar el propio pedido no genera aviso").isEmpty();

        JsonNode thread = buyerThread(buyer, p.token()).json();
        assertThat(thread.get("writable").asBoolean()).isTrue();
        assertThat(thread.get("writableUntil").isNull()).isFalse();
        assertThat(buyerPost(buyer, p.token(), "Despues de cancelar").status()).isEqualTo(201);

        admin.update("UPDATE customer_order SET closed_at = closed_at - interval '31 days' WHERE id = ?::uuid", p.id());
        ApiClient.Response late = buyerPost(buyer, p.token(), "Muy tarde");
        assertThat(late.status()).isEqualTo(409);
        assertThat(code(late)).isEqualTo("CONVERSATION_CLOSED");
        assertThat(code(f.owner().postJson(BOOKSTORE_ORDERS + "/" + p.id() + "/messages", "{\"body\":\"Tarde\"}")))
                .isEqualTo("CONVERSATION_CLOSED");
        assertThat(buyerThread(buyer, p.token()).json().get("messages")).as("sigue legible").hasSize(2);

        admin.update("UPDATE customer_order SET closed_at = closed_at - interval '400 days' WHERE id = ?::uuid", p.id());
        assertThat(maintenance.anonymizeDue()).isGreaterThanOrEqualTo(1);
        assertThat(admin.queryForObject("SELECT count(*) FROM message m JOIN conversation c ON c.id = m.conversation_id "
                + "WHERE c.order_id = ?::uuid", Integer.class, p.id())).isZero();
        assertThat(admin.queryForObject("SELECT count(*) FROM conversation WHERE order_id = ?::uuid", Integer.class,
                p.id())).isZero();
        assertThat(f.owner().get(BOOKSTORE_ORDERS + "/" + p.id() + "/messages").json().get("messages")).isEmpty();
        assertThat(buyerThread(buyer, p.token()).status()).isEqualTo(404);
    }

    @Test
    void buyerGetsStatusEmailsWithoutDetailsAndTheBookstoreGetsAWhatsAppLink() {
        Fixture f = fixture();
        Placed p = place(f, "388 400-0000");
        email.clear();
        ApiClient.Response confirmed = f.owner().postJson(BOOKSTORE_ORDERS + "/" + p.id() + "/confirm", null);
        assertThat(confirmed.status()).isEqualTo(200);
        assertThat(f.owner().postJson(BOOKSTORE_ORDERS + "/" + p.id() + "/prepare", null).status()).isEqualTo(200);
        assertThat(f.owner().postJson(BOOKSTORE_ORDERS + "/" + p.id() + "/ready", null).status()).isEqualTo(200);
        List<FakeEmailSender.OutboxEntry> status = mails("comprador@example.test",
                EmailSender.Template.ORDER_STATUS_CHANGED);
        assertThat(status).as("confirmado y listo; preparar no avisa").hasSize(2)
                .allSatisfy(e -> assertThat(e.actionUrl()).isEqualTo("/kits/pedido"));

        String url = confirmed.json().get("whatsappUrl").asString();
        assertThat(url).startsWith("https://wa.me/5493884000000?text=").contains(p.code()).doesNotContain("Adulto");
    }

    @Test
    void resendingTheLinkAnswersTheSameAlwaysAndInvalidatesTheOldLink() {
        Fixture f = fixture();
        Placed p = place(f, null);
        email.clear();
        ApiClient anon = buyer();

        ApiClient.Response wrong = anon.postJson(ORDERS + "/link-resend",
                "{\"code\":\"" + p.code() + "\",\"email\":\"otro@example.test\"}");
        ApiClient.Response unknown = anon.postJson(ORDERS + "/link-resend",
                "{\"code\":\"KL-00000000\",\"email\":\"comprador@example.test\"}");
        assertThat(wrong.status()).isEqualTo(202);
        assertThat(unknown.status()).isEqualTo(202);
        assertThat(email.outbox()).isEmpty();
        assertThat(anon.postJson(ORDERS + "/link-resend", "{\"code\":\"x\",\"email\":\"comprador@example.test\"}")
                .status()).isEqualTo(400);

        ApiClient.Response ok = anon.postJson(ORDERS + "/link-resend",
                "{\"code\":\"" + p.code().toLowerCase() + "\",\"email\":\"COMPRADOR@example.test\"}");
        assertThat(ok.status()).isEqualTo(202);
        assertThat(ok.body()).isNullOrEmpty();
        List<FakeEmailSender.OutboxEntry> sent = mails("comprador@example.test", EmailSender.Template.ORDER_LINK_RESENT);
        assertThat(sent).hasSize(1);
        String newToken = sent.get(0).actionUrl().substring("/kits/pedido/".length());
        assertThat(newToken).hasSize(43).isNotEqualTo(p.token());
        assertThat(anon.get(ORDERS + "/current", "X-Order-Token", p.token()).status()).isEqualTo(404);
        assertThat(anon.get(ORDERS + "/current", "X-Order-Token", newToken).status()).isEqualTo(200);

        // Como mucho un reenvio cada 10 minutos por pedido.
        assertThat(anon.postJson(ORDERS + "/link-resend",
                "{\"code\":\"" + p.code() + "\",\"email\":\"comprador@example.test\"}").status()).isEqualTo(202);
        assertThat(mails("comprador@example.test", EmailSender.Template.ORDER_LINK_RESENT)).hasSize(1);
        assertThat(anon.get(ORDERS + "/current", "X-Order-Token", newToken).status()).isEqualTo(200);
    }
}
