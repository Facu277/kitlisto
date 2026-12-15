package com.kitlisto.messaging;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.messaging.MessagingModels.Report;
import com.kitlisto.messaging.MessagingModels.ReportReason;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Denuncia de una conversacion por una de las partes (6b). Se une a la transaccion de quien llama, ya fijada al tenant
 * de la conversacion. Una denuncia abierta por parte y conversacion: repetir devuelve la existente. No avisa a la otra
 * parte. La auditoria guarda solo quien denuncio y el motivo (nunca texto).
 */
@Component
class ConversationReports {

    private final ReportRepository repository;
    private final AuditLog audit;

    ConversationReports(ReportRepository repository, AuditLog audit) {
        this.repository = repository;
        this.audit = audit;
    }

    Report report(UUID tenantId, UUID conversationId, String side, UUID userId, ReportReason reason) {
        Optional<Report> inserted = repository.insertOpen(tenantId, conversationId, side, userId, reason.name());
        if (inserted.isEmpty()) {
            return repository.findOpen(tenantId, conversationId, side);
        }
        boolean buyer = MessagingModels.BUYER.equals(side);
        audit.record(AuditEvent.of("CONVERSATION_REPORTED", AuditOutcome.SUCCESS,
                buyer ? ActorType.GUEST : ActorType.USER, tenantId, userId, "conversation", conversationId,
                Map.of("reporter", side, "reason", reason.name())));
        return inserted.get();
    }
}
