package com.kitlisto.identity.admin;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.providers.SimulatedMailbox;
import com.kitlisto.shared.LogMasking;
import com.kitlisto.tenancy.PlatformTransactions;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Buzón simulado para el admin (6e): permite operar la demo (activar cuentas invitadas, abrir el enlace reenviado de
 * un pedido) sin email real. Destinatario enmascarado; sin cuerpos de mensajes. Cada lectura queda auditada, porque
 * los enlaces dan acceso a una invitación, un pedido o una consulta.
 */
@Service
public class SimulatedMailboxService {

    public record Email(String recipient, String template, String subject, String actionUrl, Instant sentAt) {
    }

    private final PlatformTransactions transactions;
    private final SimulatedMailbox mailbox;
    private final AuditLog audit;

    SimulatedMailboxService(PlatformTransactions transactions, SimulatedMailbox mailbox, AuditLog audit) {
        this.transactions = transactions;
        this.mailbox = mailbox;
        this.audit = audit;
    }

    public List<Email> read(UUID adminId, int limit) {
        return transactions.asPlatformAdmin(adminId, () -> {
            List<Email> emails = mailbox.recent(limit).stream()
                    .map(e -> new Email(LogMasking.maskEmail(e.recipient()), e.template().name(), e.template().subject(),
                            e.actionUrl(), e.sentAt()))
                    .toList();
            audit.record(AuditEvent.of("ADMIN_SIMULATED_EMAILS_READ", AuditOutcome.SUCCESS, ActorType.USER, null,
                    adminId, "simulated_mailbox", null, Map.of("count", emails.size())));
            return emails;
        });
    }
}
