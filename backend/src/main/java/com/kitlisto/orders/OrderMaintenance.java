package com.kitlisto.orders;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.orders.OrderModels.Due;
import com.kitlisto.tenancy.ScopedTransactions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Tareas de pedidos sin sesion: vencer pendientes de mas de 48 h (devuelve stock) y anonimizar los datos del adulto de
 * pedidos cerrados hace mas de {@code kitlisto.orders.contact-retention-days} (por defecto 365; plazo PENDIENTE de
 * revision legal). Lee en modo mantenimiento (solo ids) y cambia cada pedido en una transaccion fijada a su tenant.
 * El log solo lleva cantidades.
 */
@Component
public class OrderMaintenance {

    private static final Logger log = LoggerFactory.getLogger(OrderMaintenance.class);
    static final int BATCH = 200;

    private final ScopedTransactions scopes;
    private final OrderRepository orders;
    private final OrderLifecycle lifecycle;
    private final AuditLog audit;
    private final Duration retention;
    private final ApplicationEventPublisher events;

    OrderMaintenance(ScopedTransactions scopes, OrderRepository orders, OrderLifecycle lifecycle, AuditLog audit,
                     @Value("${kitlisto.orders.contact-retention-days:365}") int retentionDays,
                     ApplicationEventPublisher events) {
        this.events = events;
        if (retentionDays < 1) {
            throw new IllegalArgumentException("kitlisto.orders.contact-retention-days debe ser >= 1");
        }
        this.scopes = scopes;
        this.orders = orders;
        this.lifecycle = lifecycle;
        this.audit = audit;
        this.retention = Duration.ofDays(retentionDays);
    }

    /** Vence los pendientes cuyo plazo paso. Devuelve cuantos vencio. */
    public int expireDue() {
        Instant now = lifecycle.now();
        List<Due> due = scopes.forMaintenance(() -> orders.dueForExpiry(now, BATCH));
        int expired = 0;
        for (Due d : due) {
            String status = scopes.inTenant(d.tenantId(), () -> orders.findById(d.tenantId(), d.id(), true)
                    .map(lifecycle::settle).map(OrderModels.Order::status).orElse(""));
            if (OrderModels.EXPIRED.equals(status)) {
                expired++;
            }
        }
        return expired;
    }

    /** Anonimiza los pedidos cerrados antes del plazo de retencion. Devuelve cuantos anonimizo. */
    public int anonymizeDue() {
        Instant now = lifecycle.now();
        List<Due> due = scopes.forMaintenance(() -> orders.dueForAnonymization(now.minus(retention), BATCH));
        int done = 0;
        for (Due d : due) {
            done += scopes.inTenant(d.tenantId(), () -> {
                int changed = orders.anonymize(d.tenantId(), d.id(), now);
                if (changed > 0) {
                    events.publishEvent(new OrderAnonymized(d.tenantId(), d.id())); // borra mensajes (misma tx)
                    audit.record(AuditEvent.of("ORDER_ANONYMIZED", AuditOutcome.SUCCESS, ActorType.SYSTEM,
                            d.tenantId(), null, "customer_order", d.id(), Map.of()));
                }
                return changed;
            });
        }
        return done;
    }

    /** Una pasada completa (la invoca el programador; las pruebas llaman a los metodos con un reloj fijo). */
    public void run() {
        int expired = expireDue();
        int anonymized = anonymizeDue();
        if (expired > 0 || anonymized > 0) {
            log.info("Mantenimiento de pedidos: vencidos={} anonimizados={}", expired, anonymized);
        }
    }
}
