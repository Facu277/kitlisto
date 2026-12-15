package com.kitlisto.messaging;

import com.kitlisto.messaging.MessagingModels.Due;
import com.kitlisto.messaging.MessagingModels.Inquiry;
import com.kitlisto.messaging.MessagingModels.InquirySummary;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Consultas (conversation.kind = 'INQUIRY'). Salvo los modos sin tenant indicados, siempre filtra por tenant. */
@Repository
class InquiryRepository {

    private static final String COLUMNS = "id, tenant_id, offer_id, offer_title, seller_name, status, buyer_name, "
            + "buyer_email, created_at, last_activity_at, closed_at, anonymized_at, buyer_read_seq, bookstore_read_seq, "
            + "idempotency_key, moderation_closed_at";

    private static final RowMapper<Inquiry> MAPPER = (rs, n) -> new Inquiry(rs.getObject("id", UUID.class),
            rs.getObject("tenant_id", UUID.class), rs.getObject("offer_id", UUID.class), rs.getString("offer_title"),
            rs.getString("seller_name"), rs.getString("status"), rs.getString("buyer_name"),
            rs.getString("buyer_email"), instant(rs.getObject("created_at", OffsetDateTime.class)),
            instant(rs.getObject("last_activity_at", OffsetDateTime.class)),
            instant(rs.getObject("closed_at", OffsetDateTime.class)),
            rs.getObject("anonymized_at", OffsetDateTime.class) != null, rs.getLong("buyer_read_seq"),
            rs.getLong("bookstore_read_seq"), rs.getObject("idempotency_key", UUID.class),
            rs.getObject("moderation_closed_at", OffsetDateTime.class) != null);

    private static final RowMapper<Due> DUE = (rs, n) -> new Due(rs.getObject("id", UUID.class),
            rs.getObject("tenant_id", UUID.class));

    private final JdbcClient jdbc;

    InquiryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    Inquiry insert(UUID tenantId, UUID offerId, String offerTitle, String sellerName, String buyerName,
                   String buyerEmail, String tokenHash, UUID idempotencyKey, Instant now) {
        return jdbc.sql("INSERT INTO conversation (tenant_id, kind, offer_id, offer_title, seller_name, buyer_name, "
                        + "buyer_email, access_token_hash, idempotency_key, last_activity_at, created_at, data_origin) "
                        + "VALUES (?, 'INQUIRY', ?, ?, ?, ?, ?, ?, ?, ?, ?, 'synthetic') RETURNING " + COLUMNS)
                .param(tenantId).param(offerId).param(offerTitle).param(sellerName).param(buyerName).param(buyerEmail)
                .param(tokenHash).param(idempotencyKey).param(utc(now)).param(utc(now)).query(MAPPER).single();
    }

    Optional<Inquiry> findByIdempotencyKey(UUID tenantId, UUID key) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM conversation WHERE tenant_id = ? AND kind = 'INQUIRY' "
                        + "AND idempotency_key = ? FOR UPDATE")
                .param(tenantId).param(key).query(MAPPER).optional();
    }

    /** Modo enlace de consulta (sin tenant). */
    Optional<Inquiry> findByTokenHash(String tokenHash) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM conversation WHERE kind = 'INQUIRY' AND access_token_hash = ?")
                .param(tokenHash).query(MAPPER).optional();
    }

    Optional<Inquiry> find(UUID tenantId, UUID id, boolean lock) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM conversation WHERE id = ? AND tenant_id = ? AND kind = 'INQUIRY'"
                        + (lock ? " FOR UPDATE" : ""))
                .param(id).param(tenantId).query(MAPPER).optional();
    }

    Optional<Inquiry> lockByToken(UUID tenantId, UUID id, String tokenHash) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM conversation WHERE id = ? AND tenant_id = ? AND kind = 'INQUIRY' "
                        + "AND access_token_hash = ? FOR UPDATE")
                .param(id).param(tenantId).param(tokenHash).query(MAPPER).optional();
    }

    int countOpenByEmail(UUID tenantId, String email) {
        return jdbc.sql("SELECT count(*) FROM conversation WHERE tenant_id = ? AND kind = 'INQUIRY' AND status = 'OPEN' "
                        + "AND buyer_email = ?")
                .param(tenantId).param(email).query(Integer.class).single();
    }

    private static final String UNREAD = "(SELECT count(*) FROM message m WHERE m.conversation_id = c.id "
            + "AND m.tenant_id = c.tenant_id AND m.author = 'BUYER' AND m.seq > c.bookstore_read_seq)";

    List<InquirySummary> list(UUID tenantId, String status, int limit, long offset) {
        return jdbc.sql("SELECT " + COLUMNS.replace("id, tenant_id", "c.id, c.tenant_id") + ", " + UNREAD
                        + " AS unread FROM conversation c WHERE c.tenant_id = ? AND c.kind = 'INQUIRY' "
                        + "AND (?::text IS NULL OR c.status = ?) ORDER BY c.last_activity_at DESC, c.id LIMIT ? OFFSET ?")
                .param(tenantId).param(status).param(status).param(limit).param(offset)
                .query((rs, n) -> new InquirySummary(MAPPER.mapRow(rs, n), rs.getInt("unread"))).list();
    }

    long count(UUID tenantId, String status) {
        return jdbc.sql("SELECT count(*) FROM conversation WHERE tenant_id = ? AND kind = 'INQUIRY' "
                        + "AND (?::text IS NULL OR status = ?)")
                .param(tenantId).param(status).param(status).query(Long.class).single();
    }

    int unreadTotal(UUID tenantId) {
        return jdbc.sql("SELECT coalesce(sum(" + UNREAD + "), 0) FROM conversation c WHERE c.tenant_id = ? "
                        + "AND c.kind = 'INQUIRY' AND c.status = 'OPEN'")
                .param(tenantId).query(Integer.class).single();
    }

    void touch(UUID tenantId, UUID id, Instant now) {
        jdbc.sql("UPDATE conversation SET last_activity_at = ? WHERE id = ? AND tenant_id = ?")
                .param(utc(now)).param(id).param(tenantId).update();
    }

    Inquiry close(UUID tenantId, UUID id, Instant now) {
        return jdbc.sql("UPDATE conversation SET status = 'CLOSED', closed_at = ? WHERE id = ? AND tenant_id = ? "
                        + "AND kind = 'INQUIRY' RETURNING " + COLUMNS)
                .param(utc(now)).param(id).param(tenantId).query(MAPPER).single();
    }

    /** Cierra la consulta si sigue abierta y sin actividad desde {@code cutoff} (la base decide, sin carrera). */
    boolean closeIfIdle(UUID tenantId, UUID id, Instant now, Instant cutoff) {
        return jdbc.sql("UPDATE conversation SET status = 'CLOSED', closed_at = ? WHERE id = ? AND tenant_id = ? "
                        + "AND kind = 'INQUIRY' AND status = 'OPEN' AND last_activity_at <= ?")
                .param(utc(now)).param(id).param(tenantId).param(utc(cutoff)).update() == 1;
    }

    void rotateToken(UUID tenantId, UUID id, String tokenHash) {
        jdbc.sql("UPDATE conversation SET access_token_hash = ? WHERE id = ? AND tenant_id = ?")
                .param(tokenHash).param(id).param(tenantId).update();
    }

    boolean rotateTokenForResend(UUID tenantId, UUID id, String tokenHash, Instant now, Instant notBefore) {
        return jdbc.sql("UPDATE conversation SET access_token_hash = ?, link_resent_at = ? WHERE id = ? AND tenant_id = ? "
                        + "AND kind = 'INQUIRY' AND status = 'OPEN' AND (link_resent_at IS NULL OR link_resent_at <= ?)")
                .param(tokenHash).param(utc(now)).param(id).param(tenantId).param(utc(notBefore)).update() == 1;
    }

    /** Modo busqueda por email (sin tenant): consultas abiertas de ese email. */
    List<Due> openByEmail(String email) {
        return jdbc.sql("SELECT id, tenant_id FROM conversation WHERE kind = 'INQUIRY' AND status = 'OPEN' "
                        + "AND buyer_email = ? ORDER BY last_activity_at DESC LIMIT 5")
                .param(email).query(DUE).list();
    }

    /** Mantenimiento (sin tenant): abiertas sin actividad desde {@code cutoff}. */
    List<Due> dueForClose(Instant cutoff, int limit) {
        return jdbc.sql("SELECT id, tenant_id FROM conversation WHERE kind = 'INQUIRY' AND status = 'OPEN' "
                        + "AND last_activity_at <= ? ORDER BY last_activity_at LIMIT ?")
                .param(utc(cutoff)).param(limit).query(DUE).list();
    }

    /** Mantenimiento (sin tenant): no anonimizadas sin actividad desde {@code cutoff}. */
    List<Due> dueForAnonymization(Instant cutoff, int limit) {
        return jdbc.sql("SELECT id, tenant_id FROM conversation WHERE kind = 'INQUIRY' AND anonymized_at IS NULL "
                        + "AND last_activity_at <= ? ORDER BY last_activity_at LIMIT ?")
                .param(utc(cutoff)).param(limit).query(DUE).list();
    }

    /** Borra los mensajes y los datos del comprador; la consulta queda cerrada y anonimizada. */
    int anonymize(UUID tenantId, UUID id, Instant now, Instant cutoff) {
        int changed = jdbc.sql("UPDATE conversation SET buyer_name = NULL, buyer_email = NULL, access_token_hash = NULL, "
                        + "status = 'CLOSED', closed_at = coalesce(closed_at, ?), anonymized_at = ? WHERE id = ? "
                        + "AND tenant_id = ? AND kind = 'INQUIRY' AND anonymized_at IS NULL AND last_activity_at <= ?")
                .param(utc(now)).param(utc(now)).param(id).param(tenantId).param(utc(cutoff)).update();
        if (changed > 0) {
            jdbc.sql("DELETE FROM message WHERE tenant_id = ? AND conversation_id = ?").param(tenantId).param(id).update();
        }
        return changed;
    }
}
