package com.kitlisto.identity.admin;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.messaging.ModerationQueries;
import com.kitlisto.messaging.ModerationQueries.ReportRow;
import com.kitlisto.messaging.ModerationQueries.ReviewMessage;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.PageResult;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.PlatformTransactions;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Moderacion de conversaciones denunciadas (6b). El admin ve metadatos de las denuncias; el texto de los mensajes solo
 * mientras la denuncia esta abierta, con una accion explicita que queda auditada (la base lo impone ademas). Al resolver
 * puede cerrar la conversacion. La nota de resolucion queda en la denuncia, no en la auditoria.
 */
@Service
public class ModerationService {

    public enum Outcome { DISMISSED, ACTION_TAKEN }

    public record ReportMessages(ReportRow report, List<ReviewMessage> messages) {
    }

    private final PlatformTransactions transactions;
    private final ModerationQueries queries;
    private final AuditLog audit;
    private final Clock clock;

    ModerationService(PlatformTransactions transactions, ModerationQueries queries, AuditLog audit, Clock clock) {
        this.transactions = transactions;
        this.queries = queries;
        this.audit = audit;
        this.clock = clock;
    }

    public PageResult<ReportRow> list(UUID adminId, String status, int page, int size) {
        return transactions.readAsPlatformAdmin(adminId, () -> queries.list(status, page, size));
    }

    public ReportRow get(UUID adminId, UUID reportId) {
        return transactions.readAsPlatformAdmin(adminId, () -> find(reportId));
    }

    /** Lee el texto de la conversacion denunciada. 409 si la denuncia ya no esta abierta. Auditado en la misma tx. */
    public ReportMessages readMessages(UUID adminId, UUID reportId) {
        return transactions.asPlatformAdmin(adminId, () -> {
            ReportRow report = find(reportId);
            if (!"OPEN".equals(report.status())) {
                throw notOpen();
            }
            List<ReviewMessage> messages = queries.messages(report.conversationId());
            record(adminId, "ADMIN_REPORT_MESSAGES_READ", report,
                    Map.of("conversation_id", report.conversationId().toString(), "count", messages.size()));
            return new ReportMessages(report, messages);
        });
    }

    /** Resuelve las denuncias abiertas de la conversacion y, si se pide, la cierra antes (requiere denuncia abierta). */
    public ReportRow resolve(UUID adminId, UUID reportId, Outcome outcome, String note, boolean closeConversation) {
        return transactions.asPlatformAdmin(adminId, () -> {
            ReportRow report = find(reportId);
            if (!"OPEN".equals(report.status())) {
                throw notOpen();
            }
            Instant now = clock.instant();
            boolean closed = closeConversation && queries.closeConversation(report.conversationId(), now);
            int resolved = queries.resolveConversation(report.conversationId(), outcome.name(),
                    note == null || note.isBlank() ? null : note.strip(), adminId, now);
            if (resolved == 0) {
                throw notOpen();
            }
            record(adminId, "ADMIN_REPORT_RESOLVED", report, Map.of("outcome", outcome.name(),
                    "conversation_closed", closed, "reports_resolved", resolved));
            return find(reportId);
        });
    }

    private ReportRow find(UUID reportId) {
        return queries.find(reportId).orElseThrow(ResourceNotFoundException::new);
    }

    private void record(UUID adminId, String action, ReportRow report, Map<String, Object> metadata) {
        audit.record(AuditEvent.of(action, AuditOutcome.SUCCESS, ActorType.USER, report.accountId(), adminId,
                "conversation_report", report.id(), metadata));
    }

    private static ConflictException notOpen() {
        return new ConflictException(ErrorCodes.REPORT_NOT_OPEN,
                "La denuncia ya está resuelta: los mensajes dejaron de estar disponibles para la administración.");
    }
}
