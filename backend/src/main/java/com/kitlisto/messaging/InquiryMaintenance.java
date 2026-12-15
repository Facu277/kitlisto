package com.kitlisto.messaging;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.messaging.MessagingModels.Due;
import com.kitlisto.tenancy.ScopedTransactions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Tareas de consultas sin sesion: cerrar las abiertas sin actividad hace 30 dias y borrar mensajes y datos del
 * comprador a los {@code kitlisto.messaging.inquiry-retention-days} (180 por defecto; plazo PENDIENTE de revision
 * legal) desde la ultima actividad. Lee en modo mantenimiento (solo ids) y cambia cada consulta fijado a su tenant.
 * El log solo lleva cantidades.
 */
@Component
public class InquiryMaintenance {

    private static final Logger log = LoggerFactory.getLogger(InquiryMaintenance.class);
    static final int BATCH = 200;
    static final Duration IDLE_CLOSE = Duration.ofDays(30);

    private final ScopedTransactions scopes;
    private final InquiryRepository inquiries;
    private final AuditLog audit;
    private final Clock clock;
    private final Duration retention;

    InquiryMaintenance(ScopedTransactions scopes, InquiryRepository inquiries, AuditLog audit,
                       Clock clock, @Value("${kitlisto.messaging.inquiry-retention-days:180}") int retentionDays) {
        if (retentionDays <= IDLE_CLOSE.toDays()) {
            throw new IllegalArgumentException("kitlisto.messaging.inquiry-retention-days debe ser mayor a 30");
        }
        this.scopes = scopes;
        this.inquiries = inquiries;
        this.audit = audit;
        this.clock = clock;
        this.retention = Duration.ofDays(retentionDays);
    }

    /** Cierra las consultas abiertas sin actividad desde hace 30 dias. Devuelve cuantas cerro. */
    public int closeIdle() {
        Instant now = clock.instant();
        Instant cutoff = now.minus(IDLE_CLOSE);
        List<Due> due = scopes.forMaintenance(() -> inquiries.dueForClose(cutoff, BATCH));
        int closed = 0;
        for (Due d : due) {
            closed += scopes.inTenant(d.tenantId(), () -> {
                if (!inquiries.closeIfIdle(d.tenantId(), d.id(), now, cutoff)) {
                    return 0;
                }
                audit.record(AuditEvent.of("INQUIRY_CLOSED", AuditOutcome.SUCCESS, ActorType.SYSTEM, d.tenantId(),
                        null, "conversation", d.id(), Map.of()));
                return 1;
            });
        }
        return closed;
    }

    /** Borra mensajes y datos del comprador de las consultas sin actividad desde el plazo de retencion. */
    public int anonymizeDue() {
        Instant now = clock.instant();
        Instant cutoff = now.minus(retention);
        List<Due> due = scopes.forMaintenance(() -> inquiries.dueForAnonymization(cutoff, BATCH));
        int done = 0;
        for (Due d : due) {
            done += scopes.inTenant(d.tenantId(), () -> {
                int changed = inquiries.anonymize(d.tenantId(), d.id(), now, cutoff);
                if (changed > 0) {
                    audit.record(AuditEvent.of("INQUIRY_ANONYMIZED", AuditOutcome.SUCCESS, ActorType.SYSTEM,
                            d.tenantId(), null, "conversation", d.id(), Map.of()));
                }
                return changed;
            });
        }
        return done;
    }

    public void run() {
        int closed = closeIdle();
        int anonymized = anonymizeDue();
        if (closed > 0 || anonymized > 0) {
            log.info("Mantenimiento de consultas: cerradas={} anonimizadas={}", closed, anonymized);
        }
    }
}
