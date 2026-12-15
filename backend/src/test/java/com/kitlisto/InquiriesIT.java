package com.kitlisto;

import com.kitlisto.messaging.InquiryMaintenance;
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
 * Consultas sobre ofertas sin pedido (Fase 5d): crear desde una oferta visible con email obligatorio, solo
 * participantes, aislamiento entre librerias, limites, cierre manual y automatico, borrado a los 180 dias, avisos sin
 * el texto y reenvio de enlaces que responde siempre igual.
 */
class InquiriesIT extends AbstractOfferIT {

    private static final String CONVERSATIONS = "/api/v1/conversations";
    private static final String INBOX = "/api/v1/bookstore/inquiries";
    private static final String TOKEN = "X-Conversation-Token";
    private static final String SECRET_TEXT = "Pregunta ficticia que nunca debe salir por email 456";

    @Autowired
    private InquiryMaintenance maintenance;
    @Autowired
    private FakeEmailSender email;

    private record Created(String token, String id, ApiClient.Response response) {
    }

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

    private static String body(String offerId, String mail, String text) {
        return "{\"offerId\":\"" + offerId + "\",\"buyerName\":\"Adulto Ficticio\",\"buyerEmail\":\"" + mail
                + "\",\"body\":\"" + text + "\",\"acceptTerms\":true}";
    }

    private Created ask(ApiClient api, String offerId, String mail, String key) {
        ApiClient.Response r = api.postJson(CONVERSATIONS, body(offerId, mail, SECRET_TEXT), "Idempotency-Key", key);
        if (r.status() >= 300) {
            return new Created(null, null, r);
        }
        return new Created(r.json().get("accessToken").asString(), r.json().get("inquiry").get("id").asString(), r);
    }

    private Created ask(String offerId, String mail) {
        Created c = ask(buyer(), offerId, mail, UUID.randomUUID().toString());
        assertThat(c.response().status()).as(c.response().body()).isEqualTo(201);
        return c;
    }

    /** Lleva la ultima actividad de la consulta a {@code ago} antes del reloj de la aplicacion. */
    private void age(String id, Duration ago) {
        admin.update("UPDATE conversation SET last_activity_at = ? WHERE id = ?::uuid",
                clock.instant().minus(ago).atOffset(java.time.ZoneOffset.UTC), id);
    }

    private List<FakeEmailSender.OutboxEntry> mails(String recipient, EmailSender.Template template) {
        return email.outbox().stream()
                .filter(e -> e.recipient().equals(recipient) && e.subject().equals(template.subject())).toList();
    }

    @Test
    void buyerAsksAndTheBookstoreAnswersWithUnreadCountsAndEmailsWithoutTheText() {
        Fixture f = fixture();
        String offerId = visibleOffer(f);
        String owner = f.store().owner().email();
        email.clear();
        ApiClient buyer = buyer();
        String key = UUID.randomUUID().toString();

        Created c = ask(buyer, offerId, "  Consulta@Example.test ", key);
        assertThat(c.response().status()).as(c.response().body()).isEqualTo(201);
        assertThat(c.token()).hasSize(43);
        assertThat(c.response().header("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
        JsonNode inquiry = c.response().json().get("inquiry");
        assertThat(inquiry.get("status").asString()).isEqualTo("OPEN");
        assertThat(inquiry.get("buyerEmail").asString()).isEqualTo("consulta@example.test");
        assertThat(inquiry.get("messages")).hasSize(1);
        assertThat(c.response().body()).doesNotContain(f.store().tenantId().toString()).doesNotContain(key);

        // Repetir la misma clave devuelve la misma consulta con un enlace nuevo (el anterior deja de valer).
        Created replay = ask(buyer, offerId, "consulta@example.test", key);
        assertThat(replay.response().status()).isEqualTo(200);
        assertThat(replay.id()).isEqualTo(c.id());
        assertThat(buyer.get(CONVERSATIONS + "/current", TOKEN, c.token()).status()).isEqualTo(404);
        String token = replay.token();

        // La libreria (OWNER y STAFF) ve la bandeja y los no leidos; la consulta no cuenta en los de pedidos.
        assertThat(f.owner().get(INBOX + "/unread").json().get("total").asInt()).isOne();
        assertThat(f.owner().get("/api/v1/bookstore/messages/unread").json().get("total").asInt()).isZero();
        ApiClient staff = loggedIn(f.store().staff().email());
        JsonNode page = staff.get(INBOX + "?status=OPEN").json();
        assertThat(page.get("items")).hasSize(1);
        assertThat(page.get("items").get(0).get("unread").asInt()).isOne();
        assertThat(page.get("items").get(0).get("buyerName").asString()).isEqualTo("Adulto Ficticio");
        JsonNode detail = staff.get(INBOX + "/" + c.id()).json();
        assertThat(detail.get("messages").get(0).get("body").asString()).isEqualTo(SECRET_TEXT);
        assertThat(staff.postJson(INBOX + "/" + c.id() + "/read", null).status()).isEqualTo(204);
        assertThat(f.owner().get(INBOX + "/unread").json().get("total").asInt()).isZero();
        ApiClient.Response reply = staff.postJson(INBOX + "/" + c.id() + "/messages", "{\"body\":\"Respuesta ficticia\"}");
        assertThat(reply.status()).as(reply.body()).isEqualTo(201);

        JsonNode view = buyer.get(CONVERSATIONS + "/current", TOKEN, token).json();
        assertThat(view.get("messages")).hasSize(2);
        assertThat(view.get("unread").asInt()).isOne();
        assertThat(buyer.postJson(CONVERSATIONS + "/current/read", null, TOKEN, token).status()).isEqualTo(204);
        assertThat(buyer.get(CONVERSATIONS + "/current", TOKEN, token).json().get("unread").asInt()).isZero();
        assertThat(buyer.postJson(CONVERSATIONS + "/current/messages", "{\"body\":\"Gracias\"}", TOKEN, token)
                .status()).isEqualTo(201);

        // Emails: enlace al comprador (dos: crear y repetir), un aviso por lado en 15 minutos, nunca el texto.
        assertThat(mails("consulta@example.test", EmailSender.Template.INQUIRY_CREATED)).hasSize(2)
                .allSatisfy(e -> assertThat(e.actionUrl()).startsWith("/kits/consulta/"));
        assertThat(mails(owner, EmailSender.Template.NEW_MESSAGE_ACTIVITY)).hasSize(1)
                .allSatisfy(e -> assertThat(e.actionUrl()).isEqualTo("/inquiries/" + c.id()));
        assertThat(mails("consulta@example.test", EmailSender.Template.NEW_MESSAGE_ACTIVITY)).hasSize(1)
                .allSatisfy(e -> assertThat(e.actionUrl()).isEqualTo("/kits/consulta"));
        assertThat(email.outbox()).noneMatch(e -> (e.subject() + e.text() + e.actionUrl()).contains("ficticia"));

        // Auditoria sin datos personales ni texto.
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id = ?::uuid AND "
                + "(metadata::text LIKE '%ficticia%' OR metadata::text LIKE '%example.test%')", Integer.class, c.id()))
                .isZero();
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id = ?::uuid AND action IN "
                + "('INQUIRY_CREATED','MESSAGE_POSTED')", Integer.class, c.id())).isEqualTo(3);
    }

    @Test
    void onlyVisibleOffersAcceptInquiriesAndInputIsValidated() {
        Fixture f = fixture();
        String draft = readyOffer(f);
        ApiClient anon = buyer();
        assertThat(ask(anon, draft, "a@example.test", UUID.randomUUID().toString()).response().status())
                .isEqualTo(404);
        assertThat(ask(anon, UUID.randomUUID().toString(), "a@example.test", UUID.randomUUID().toString())
                .response().status()).isEqualTo(404);
        String offerId = visibleOffer(f);
        assertThat(ask(anon, offerId, "sin-arroba", UUID.randomUUID().toString()).response().status()).isEqualTo(400);
        assertThat(anon.postJson(CONVERSATIONS, body(offerId, "", "Hola"), "Idempotency-Key",
                UUID.randomUUID().toString()).status()).isEqualTo(400);
        assertThat(anon.postJson(CONVERSATIONS, body(offerId, "a@example.test", "Hola").replace("true", "false"),
                "Idempotency-Key", UUID.randomUUID().toString()).status()).isEqualTo(400);
        assertThat(anon.postJson(CONVERSATIONS, body(offerId, "a@example.test", "Hola")).status()).isEqualTo(400);
        assertThat(anon.postJson(CONVERSATIONS, body(offerId, "a@example.test", "x".repeat(1001)), "Idempotency-Key",
                UUID.randomUUID().toString()).status()).isEqualTo(400);
        assertThat(anon.get(CONVERSATIONS + "/current", TOKEN, "no-es-un-enlace").status()).isEqualTo(404);
        assertThat(anon.get(CONVERSATIONS + "/current", TOKEN, "A".repeat(43)).status()).isEqualTo(404);

        // Misma clave con otro email: conflicto.
        String key = UUID.randomUUID().toString();
        assertThat(ask(anon, offerId, "a@example.test", key).response().status()).isEqualTo(201);
        assertThat(ask(anon, offerId, "b@example.test", key).response().status()).isEqualTo(409);

        // Hasta 3 consultas abiertas por email y libreria.
        ask(offerId, "a@example.test");
        ask(offerId, "a@example.test");
        Created fourth = ask(anon, offerId, "a@example.test", UUID.randomUUID().toString());
        assertThat(fourth.response().status()).isEqualTo(409);
        assertThat(fourth.response().json().get("code").asString()).isEqualTo("INQUIRY_LIMIT");
        assertThat(ask(anon, offerId, "otro@example.test", UUID.randomUUID().toString()).response().status())
                .isEqualTo(201);
    }

    @Test
    void anotherBookstoreAndAnonymousUsersCannotSeeOrWrite() {
        Fixture a = fixture();
        Fixture b = fixture();
        Created c = ask(visibleOffer(a), "aislado@example.test");

        assertThat(b.owner().get(INBOX + "/" + c.id()).status()).isEqualTo(404);
        assertThat(b.owner().postJson(INBOX + "/" + c.id() + "/messages", "{\"body\":\"Intruso\"}").status())
                .isEqualTo(404);
        assertThat(b.owner().postJson(INBOX + "/" + c.id() + "/close", null).status()).isEqualTo(404);
        assertThat(b.owner().get(INBOX).json().get("items")).isEmpty();
        assertThat(b.owner().get(INBOX + "/unread").json().get("total").asInt()).isZero();
        assertThat(buyer().get(INBOX + "/" + c.id()).status()).isEqualTo(401);
        assertThat(admin.queryForObject("SELECT count(*) FROM message WHERE body = 'Intruso'", Integer.class)).isZero();
    }

    @Test
    void closedInquiriesRejectMessagesAndIdleOnesCloseAfterThirtyDays() {
        Fixture f = fixture();
        String offerId = visibleOffer(f);
        Created byBookstore = ask(offerId, "cierre@example.test");
        Created byBuyer = ask(offerId, "cierre@example.test");
        Created idle = ask(offerId, "cierre@example.test");
        ApiClient anon = buyer();

        JsonNode closed = f.owner().postJson(INBOX + "/" + byBookstore.id() + "/close", null).json();
        assertThat(closed.get("status").asString()).isEqualTo("CLOSED");
        assertThat(closed.get("writable").asBoolean()).isFalse();
        ApiClient.Response rejected = anon.postJson(CONVERSATIONS + "/current/messages", "{\"body\":\"Hola\"}", TOKEN,
                byBookstore.token());
        assertThat(rejected.status()).isEqualTo(409);
        assertThat(rejected.json().get("code").asString()).isEqualTo("CONVERSATION_CLOSED");
        assertThat(f.owner().postJson(INBOX + "/" + byBookstore.id() + "/messages", "{\"body\":\"Hola\"}").status())
                .isEqualTo(409);
        // Cerrar libera el cupo de consultas abiertas.
        ask(offerId, "cierre@example.test");

        assertThat(anon.postJson(CONVERSATIONS + "/current/close", null, TOKEN, byBuyer.token()).json()
                .get("status").asString()).isEqualTo("CLOSED");
        assertThat(anon.get(CONVERSATIONS + "/current", TOKEN, byBuyer.token()).status()).isEqualTo(200);

        // El reloj de prueba es compartido: se envejece la consulta en la base en lugar de adelantarlo semanas.
        age(idle.id(), Duration.ofDays(29));
        assertThat(anon.postJson(CONVERSATIONS + "/current/messages", "{\"body\":\"Sigo aca\"}", TOKEN, idle.token())
                .status()).isEqualTo(201);
        maintenance.closeIdle();
        assertThat(anon.get(CONVERSATIONS + "/current", TOKEN, idle.token()).json().get("status").asString())
                .as("el mensaje renueva la actividad").isEqualTo("OPEN");
        age(idle.id(), Duration.ofDays(30));
        maintenance.closeIdle();
        assertThat(anon.get(CONVERSATIONS + "/current", TOKEN, idle.token()).json().get("status").asString())
                .isEqualTo("CLOSED");
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id = ?::uuid AND "
                + "action = 'INQUIRY_CLOSED' AND actor_type = 'SYSTEM'", Integer.class, idle.id())).isOne();
    }

    @Test
    void messagesAndBuyerDataAreDeletedOneHundredEightyDaysAfterTheLastActivity() {
        Fixture f = fixture();
        String offerId = visibleOffer(f);
        Created old = ask(offerId, "borrado@example.test");
        Created recent = ask(offerId, "borrado@example.test");
        age(old.id(), Duration.ofDays(180));
        age(recent.id(), Duration.ofDays(179));
        maintenance.anonymizeDue();

        assertThat(buyer().get(CONVERSATIONS + "/current", TOKEN, old.token()).status()).isEqualTo(404);
        JsonNode gone = f.owner().get(INBOX + "/" + old.id()).json();
        assertThat(gone.get("anonymized").asBoolean()).isTrue();
        assertThat(gone.get("messages")).isEmpty();
        assertThat(gone.get("buyerName").isNull()).isTrue();
        assertThat(gone.get("status").asString()).isEqualTo("CLOSED");
        assertThat(admin.queryForObject("SELECT count(*) FROM conversation WHERE id = ?::uuid AND buyer_email IS NULL "
                + "AND access_token_hash IS NULL", Integer.class, old.id())).isOne();
        assertThat(buyer().get(CONVERSATIONS + "/current", TOKEN, recent.token()).status()).isEqualTo(200);
        assertThat(admin.queryForObject("SELECT count(*) FROM message WHERE conversation_id = ?::uuid", Integer.class,
                recent.id())).isOne();
    }

    @Test
    void resendingLinksAnswersTheSameAlwaysAndInvalidatesOldLinks() {
        Fixture f = fixture();
        String offerId = visibleOffer(f);
        Created first = ask(offerId, "reenvio@example.test");
        Created second = ask(offerId, "reenvio@example.test");
        f.owner().postJson(INBOX + "/" + second.id() + "/close", null);
        email.clear();
        ApiClient anon = buyer();

        ApiClient.Response unknown = anon.postJson(CONVERSATIONS + "/link-resend", "{\"email\":\"nadie@example.test\"}");
        assertThat(unknown.status()).isEqualTo(202);
        assertThat(email.outbox()).isEmpty();
        assertThat(anon.postJson(CONVERSATIONS + "/link-resend", "{\"email\":\"\"}").status()).isEqualTo(400);

        ApiClient.Response ok = anon.postJson(CONVERSATIONS + "/link-resend", "{\"email\":\"REENVIO@example.test\"}");
        assertThat(ok.status()).isEqualTo(202);
        assertThat(ok.body()).isNullOrEmpty();
        List<FakeEmailSender.OutboxEntry> sent = mails("reenvio@example.test",
                EmailSender.Template.INQUIRY_LINK_RESENT);
        assertThat(sent).hasSize(1); // solo la abierta
        String newToken = sent.get(0).actionUrl().substring("/kits/consulta/".length());
        assertThat(anon.get(CONVERSATIONS + "/current", TOKEN, first.token()).status()).isEqualTo(404);
        assertThat(anon.get(CONVERSATIONS + "/current", TOKEN, newToken).json().get("id").asString())
                .isEqualTo(first.id());

        // Como mucho un reenvio cada 10 minutos por consulta.
        anon.postJson(CONVERSATIONS + "/link-resend", "{\"email\":\"reenvio@example.test\"}");
        assertThat(mails("reenvio@example.test", EmailSender.Template.INQUIRY_LINK_RESENT)).hasSize(1);
        assertThat(anon.get(CONVERSATIONS + "/current", TOKEN, newToken).status()).isEqualTo(200);
    }
}
