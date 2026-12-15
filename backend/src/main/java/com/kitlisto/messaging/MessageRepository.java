package com.kitlisto.messaging;

import com.kitlisto.messaging.MessagingModels.Conversation;
import com.kitlisto.messaging.MessagingModels.Message;
import com.kitlisto.messaging.MessagingModels.UnreadByOrder;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Acceso a conversaciones y mensajes. Siempre dentro de una transaccion fijada al tenant (RLS) y filtrando tenant. */
@Repository
class MessageRepository {

    private static final String SYNTHETIC = "synthetic";

    private static final RowMapper<Conversation> CONVERSATION = (rs, n) -> new Conversation(
            rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), rs.getObject("order_id", UUID.class),
            rs.getLong("buyer_read_seq"), rs.getLong("bookstore_read_seq"),
            instant(rs.getObject("moderation_closed_at", OffsetDateTime.class)));

    private static final RowMapper<Message> MESSAGE = (rs, n) -> new Message(rs.getObject("id", UUID.class),
            rs.getLong("seq"), rs.getString("author"), rs.getString("body"), instant(rs.getObject("created_at", OffsetDateTime.class)));

    private final JdbcClient jdbc;

    MessageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    Optional<Conversation> find(UUID tenantId, UUID orderId) {
        return jdbc.sql("SELECT id, tenant_id, order_id, buyer_read_seq, bookstore_read_seq, moderation_closed_at FROM conversation "
                        + "WHERE tenant_id = ? AND order_id = ?")
                .param(tenantId).param(orderId).query(CONVERSATION).optional();
    }

    /** Crea la conversacion del pedido si no existe (idempotente ante carreras) y la devuelve bloqueada. */
    Conversation getOrCreate(UUID tenantId, UUID orderId, UUID offerId) {
        jdbc.sql("INSERT INTO conversation (tenant_id, kind, order_id, offer_id, data_origin) VALUES (?, 'ORDER', ?, ?, ?) "
                        + "ON CONFLICT (order_id) DO NOTHING")
                .param(tenantId).param(orderId).param(offerId).param(SYNTHETIC).update();
        return jdbc.sql("SELECT id, tenant_id, order_id, buyer_read_seq, bookstore_read_seq, moderation_closed_at FROM conversation "
                        + "WHERE tenant_id = ? AND order_id = ? FOR UPDATE")
                .param(tenantId).param(orderId).query(CONVERSATION).single();
    }

    List<Message> messages(UUID tenantId, UUID conversationId) {
        return jdbc.sql("SELECT id, seq, author, body, created_at FROM message WHERE tenant_id = ? AND conversation_id = ? "
                        + "ORDER BY created_at, seq")
                .param(tenantId).param(conversationId).query(MESSAGE).list();
    }

    Message insert(UUID tenantId, UUID conversationId, String author, UUID authorUserId, String body, Instant at) {
        return jdbc.sql("INSERT INTO message (tenant_id, conversation_id, author, author_user_id, body, created_at, "
                        + "data_origin) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id, seq, author, body, created_at")
                .param(tenantId).param(conversationId).param(author).param(authorUserId).param(body).param(utc(at))
                .param(SYNTHETIC).query(MESSAGE).single();
    }

    /** Marca leido hasta el ultimo mensaje actual para una de las partes ({@code BUYER} o {@code BOOKSTORE}). */
    void markRead(UUID tenantId, UUID conversationId, String side) {
        String column = MessagingModels.BUYER.equals(side) ? "buyer_read_seq" : "bookstore_read_seq";
        jdbc.sql("UPDATE conversation c SET " + column + " = greatest(c." + column + ", (SELECT coalesce(max(m.seq), 0) "
                        + "FROM message m WHERE m.conversation_id = c.id AND m.tenant_id = c.tenant_id)) "
                        + "WHERE c.id = ? AND c.tenant_id = ?")
                .param(conversationId).param(tenantId).update();
    }

    /**
     * Reserva el aviso a una de las partes si no se le aviso desde {@code notBefore}. Devuelve si corresponde avisar
     * (como mucho un aviso por ventana y conversacion).
     */
    boolean claimNotification(UUID tenantId, UUID conversationId, String side, Instant now, Instant notBefore) {
        String column = MessagingModels.BUYER.equals(side) ? "buyer_notified_at" : "bookstore_notified_at";
        return jdbc.sql("UPDATE conversation SET " + column + " = ? WHERE id = ? AND tenant_id = ? AND ("
                        + column + " IS NULL OR " + column + " <= ?)")
                .param(utc(now)).param(conversationId).param(tenantId).param(utc(notBefore)).update() == 1;
    }

    /** Mensajes del comprador sin leer por la libreria, por pedido. */
    List<UnreadByOrder> unreadForBookstore(UUID tenantId) {
        return jdbc.sql("SELECT c.order_id, count(*) AS unread FROM conversation c "
                        + "JOIN message m ON m.conversation_id = c.id AND m.tenant_id = c.tenant_id "
                        + "WHERE c.tenant_id = ? AND c.kind = 'ORDER' AND m.author = 'BUYER' "
                        + "AND m.seq > c.bookstore_read_seq "
                        + "GROUP BY c.order_id ORDER BY max(m.created_at) DESC LIMIT 100")
                .param(tenantId)
                .query((rs, n) -> new UnreadByOrder(rs.getObject("order_id", UUID.class), rs.getInt("unread")))
                .list();
    }

    /** Borra la conversacion de un pedido y sus mensajes (anonimizacion). Devuelve cuantos mensajes borro. */
    int deleteForOrder(UUID tenantId, UUID orderId) {
        // Las denuncias no frenan el borrado por plazo: se borran con la conversacion (la auditoria guarda metadatos).
        jdbc.sql("DELETE FROM conversation_report WHERE tenant_id = ? AND conversation_id IN "
                        + "(SELECT id FROM conversation WHERE tenant_id = ? AND order_id = ?)")
                .param(tenantId).param(tenantId).param(orderId).update();
        int deleted = jdbc.sql("DELETE FROM message WHERE tenant_id = ? AND conversation_id IN "
                        + "(SELECT id FROM conversation WHERE tenant_id = ? AND order_id = ?)")
                .param(tenantId).param(tenantId).param(orderId).update();
        jdbc.sql("DELETE FROM conversation WHERE tenant_id = ? AND order_id = ?").param(tenantId).param(orderId).update();
        return deleted;
    }
}
