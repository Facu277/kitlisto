package com.kitlisto.messaging;

import com.kitlisto.shared.PageResult;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class JdbcModerationQueries implements ModerationQueries {

    private static final String SELECT = """
            SELECT r.id, r.tenant_id, t.name AS tenant_name, r.conversation_id, c.kind, c.offer_title, r.reporter,
                   r.reason, r.status, r.created_at, r.resolved_at, r.resolution_note, c.created_at AS conversation_created_at,
                   c.moderation_closed_at, c.anonymized_at IS NOT NULL AS messages_deleted,
                   (SELECT count(*) FROM conversation_report o
                     WHERE o.conversation_id = r.conversation_id AND o.status = 'OPEN') AS open_reports
              FROM conversation_report r
              JOIN conversation c ON c.id = r.conversation_id AND c.tenant_id = r.tenant_id
              LEFT JOIN tenant t ON t.id = r.tenant_id
            """;

    private static final RowMapper<ReportRow> ROW = (rs, n) -> new ReportRow(rs.getObject("id", UUID.class),
            rs.getObject("tenant_id", UUID.class), rs.getString("tenant_name"),
            rs.getObject("conversation_id", UUID.class), rs.getString("kind"), rs.getString("offer_title"),
            rs.getString("reporter"), rs.getString("reason"), rs.getString("status"),
            instant(rs.getObject("created_at", OffsetDateTime.class)),
            instant(rs.getObject("resolved_at", OffsetDateTime.class)), rs.getString("resolution_note"),
            instant(rs.getObject("conversation_created_at", OffsetDateTime.class)),
            instant(rs.getObject("moderation_closed_at", OffsetDateTime.class)), rs.getBoolean("messages_deleted"),
            rs.getInt("open_reports"));

    private final JdbcClient jdbc;

    JdbcModerationQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Solo dentro de la transaccion de quien llama (modo admin de plataforma). Sin una, cada sentencia abriria una
     * conexion sin contexto RLS: no veria nada, pero es un error de uso que conviene cortar.
     */
    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("ModerationQueries requiere una transaccion en modo admin de plataforma");
        }
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    @Override
    public PageResult<ReportRow> list(String status, int page, int size) {
        requireTransaction();
        long total = jdbc.sql("SELECT count(*) FROM conversation_report r "
                        + "WHERE (CAST(:status AS text) IS NULL OR r.status = CAST(:status AS text))")
                .param("status", status, Types.VARCHAR).query(Long.class).single();
        List<ReportRow> items = jdbc.sql(SELECT + " WHERE (CAST(:status AS text) IS NULL OR r.status = CAST(:status AS text))"
                        + " ORDER BY (r.status = 'OPEN') DESC, r.created_at DESC, r.id LIMIT :limit OFFSET :offset")
                .param("status", status, Types.VARCHAR).param("limit", size).param("offset", (long) page * size)
                .query(ROW).list();
        return PageResult.of(items, page, size, total);
    }

    @Override
    public Optional<ReportRow> find(UUID reportId) {
        requireTransaction();
        return jdbc.sql(SELECT + " WHERE r.id = :id")
                .param("id", reportId).query(ROW).optional();
    }

    @Override
    public List<ReviewMessage> messages(UUID conversationId) {
        requireTransaction();
        return jdbc.sql("SELECT id, author, body, created_at FROM message WHERE conversation_id = ? "
                        + "ORDER BY created_at, seq")
                .param(conversationId)
                .query((rs, n) -> new ReviewMessage(rs.getObject("id", UUID.class), rs.getString("author"),
                        rs.getString("body"), instant(rs.getObject("created_at", OffsetDateTime.class))))
                .list();
    }

    @Override
    public int resolveConversation(UUID conversationId, String status, String note, UUID adminId, Instant now) {
        requireTransaction();
        return jdbc.sql("UPDATE conversation_report SET status = ?, resolution_note = ?, resolved_by = ?, "
                        + "resolved_at = ? WHERE conversation_id = ? AND status = 'OPEN'")
                .param(status).param(note).param(adminId).param(now.atOffset(ZoneOffset.UTC)).param(conversationId)
                .update();
    }

    @Override
    public boolean closeConversation(UUID conversationId, Instant now) {
        requireTransaction();
        return jdbc.sql("UPDATE conversation SET status = 'CLOSED', closed_at = coalesce(closed_at, ?), "
                        + "moderation_closed_at = ? WHERE id = ? AND moderation_closed_at IS NULL")
                .param(now.atOffset(ZoneOffset.UTC)).param(now.atOffset(ZoneOffset.UTC)).param(conversationId)
                .update() == 1;
    }
}
