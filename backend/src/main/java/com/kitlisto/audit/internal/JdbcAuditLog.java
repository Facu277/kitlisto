package com.kitlisto.audit.internal;

import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.shared.DataOrigin;
import com.kitlisto.shared.RequestIds;
import com.kitlisto.tenancy.RlsSession;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Types;
import java.util.Optional;
import java.util.UUID;

/**
 * INSERT sin RETURNING: la politica SELECT de audit_log solo expone el tenant activo, y los eventos de plataforma
 * (tenant NULL) no son legibles para la aplicacion. El UUID se genera aca.
 */
@Service
class JdbcAuditLog implements AuditLog {

    private final JdbcClient jdbc;
    private final RlsSession rls;
    private final JsonMapper json;

    JdbcAuditLog(JdbcClient jdbc, RlsSession rls, JsonMapper json) {
        this.jdbc = jdbc;
        this.rls = rls;
        this.json = json;
    }

    @Override
    @Transactional
    public void record(AuditEvent event) {
        insert(event);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIndependent(AuditEvent event) {
        insert(event);
    }

    private void insert(AuditEvent event) {
        Optional<UUID> bound = rls.currentTenant();
        if (bound.isPresent()) {
            // Transaccion del llamador ya fijada: no se toca su contexto, solo se comprueba coherencia.
            if (!bound.get().equals(event.tenantId())) {
                throw new IllegalStateException("El tenant del evento de auditoria no coincide con el de la transaccion en curso");
            }
        } else if (event.tenantId() != null && !rls.platformAdminBound()) {
            // (En modo admin de plataforma el evento conserva el tenant afectado sin cambiar el contexto.)
            rls.bindTenant(event.tenantId(), event.actorUserId());
        }
        jdbc.sql("""
                        INSERT INTO audit_log (id, tenant_id, actor_user_id, actor_type, action, entity_type, entity_id,
                                               outcome, request_id, metadata, data_origin)
                        VALUES (:id, :tenantId, :actorUserId, :actorType, :action, :entityType, :entityId,
                                :outcome, :requestId, CAST(:metadata AS jsonb), :dataOrigin)
                        """)
                .param("id", UUID.randomUUID())
                .param("tenantId", event.tenantId(), Types.OTHER)
                .param("actorUserId", event.actorUserId(), Types.OTHER)
                .param("actorType", event.actorType().name())
                .param("action", event.action())
                .param("entityType", event.entityType(), Types.VARCHAR)
                .param("entityId", event.entityId(), Types.OTHER)
                .param("outcome", event.outcome().name())
                .param("requestId", RequestIds.current(), Types.VARCHAR)
                .param("metadata", json.writeValueAsString(event.metadata()))
                .param("dataOrigin", DataOrigin.SYNTHETIC)
                .update();
    }
}
