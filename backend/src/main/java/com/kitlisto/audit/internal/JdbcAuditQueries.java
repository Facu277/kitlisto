package com.kitlisto.audit.internal;

import com.kitlisto.audit.AuditQueries;
import com.kitlisto.shared.PageResult;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Types;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

@Service
class JdbcAuditQueries implements AuditQueries {

    private static final TypeReference<Map<String, Object>> METADATA = new TypeReference<>() {
    };
    private static final String WHERE = """
             WHERE (CAST(:tenantId AS uuid) IS NULL OR a.tenant_id = CAST(:tenantId AS uuid))
               AND (CAST(:action AS text) IS NULL OR a.action = CAST(:action AS text))
               AND (CAST(:outcome AS text) IS NULL OR a.outcome = CAST(:outcome AS text))
               AND (CAST(:from AS timestamptz) IS NULL OR a.created_at >= CAST(:from AS timestamptz))
               AND (CAST(:to AS timestamptz) IS NULL OR a.created_at < CAST(:to AS timestamptz))
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    JdbcAuditQueries(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public PageResult<Entry> search(Filter filter, int page, int size) {
        long total = bind(jdbc.sql("SELECT count(*) FROM audit_log a" + WHERE), filter).query(Long.class).single();
        var items = bind(jdbc.sql("""
                        SELECT a.id, a.created_at, a.tenant_id, t.name AS tenant_name, a.actor_type, a.actor_user_id,
                               a.action, a.entity_type, a.entity_id, a.outcome, a.request_id, a.metadata::text AS metadata
                          FROM audit_log a LEFT JOIN tenant t ON t.id = a.tenant_id
                        """ + WHERE + " ORDER BY a.created_at DESC, a.id DESC LIMIT :limit OFFSET :offset"), filter)
                .param("limit", size).param("offset", (long) page * size)
                .query((rs, n) -> new Entry(rs.getObject("id", UUID.class),
                        rs.getTimestamp("created_at").toInstant(), rs.getObject("tenant_id", UUID.class),
                        rs.getString("tenant_name"), rs.getString("actor_type"),
                        rs.getObject("actor_user_id", UUID.class), rs.getString("action"),
                        rs.getString("entity_type"), rs.getObject("entity_id", UUID.class), rs.getString("outcome"),
                        rs.getString("request_id"), json.readValue(rs.getString("metadata"), METADATA)))
                .list();
        return PageResult.of(items, page, size, total);
    }

    private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec, Filter f) {
        return spec.param("tenantId", f.accountId(), Types.OTHER)
                .param("action", f.action(), Types.VARCHAR)
                .param("outcome", f.outcome() == null ? null : f.outcome().name(), Types.VARCHAR)
                .param("from", f.from() == null ? null : f.from().atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("to", f.to() == null ? null : f.to().atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
    }
}
