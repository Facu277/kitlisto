package com.kitlisto.messaging;

import com.kitlisto.messaging.MessagingModels.Report;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/** Denuncias de las partes (6b). Siempre dentro de una transaccion fijada al tenant (RLS) y filtrando tenant. */
@Repository
class ReportRepository {

    private static final String COLUMNS = "id, reason, status, created_at";

    private final JdbcClient jdbc;

    ReportRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Crea la denuncia abierta de esa parte; vacio si ya habia una (indice unico parcial, sin carrera). */
    Optional<Report> insertOpen(UUID tenantId, UUID conversationId, String side, UUID userId, String reason) {
        return jdbc.sql("INSERT INTO conversation_report (tenant_id, conversation_id, reporter, reporter_user_id, reason, "
                        + "data_origin) VALUES (?, ?, ?, ?, ?, 'synthetic') "
                        + "ON CONFLICT (conversation_id, reporter) WHERE status = 'OPEN' DO NOTHING RETURNING " + COLUMNS)
                .param(tenantId).param(conversationId).param(side).param(userId).param(reason)
                .query((rs, n) -> map(rs, false)).optional();
    }

    Report findOpen(UUID tenantId, UUID conversationId, String side) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM conversation_report WHERE tenant_id = ? AND conversation_id = ? "
                        + "AND reporter = ? AND status = 'OPEN'")
                .param(tenantId).param(conversationId).param(side).query((rs, n) -> map(rs, true)).single();
    }

    private static Report map(ResultSet rs, boolean replayed) throws SQLException {
        return new Report(rs.getObject("id", UUID.class), rs.getString("reason"), rs.getString("status"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(), replayed);
    }
}
