package com.kitlisto.orders;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.offers.OfferStockLedger;
import com.kitlisto.orders.OrderModels.Order;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Reglas de transicion comunes (libreria, comprador y mantenimiento). Se une a la transaccion de quien llama, ya
 * fijada al tenant del pedido y con el pedido bloqueado. Cerrar por cancelacion, rechazo o vencimiento devuelve el
 * stock. La auditoria nunca lleva nombre ni contacto.
 */
@Component
class OrderLifecycle {

    private final OrderRepository orders;
    private final OfferStockLedger stock;
    private final AuditLog audit;
    private final Clock clock;

    OrderLifecycle(OrderRepository orders, OfferStockLedger stock, AuditLog audit, Clock clock) {
        this.orders = orders;
        this.stock = stock;
        this.audit = audit;
        this.clock = clock;
    }

    Instant now() {
        return clock.instant();
    }

    /** Vence un pedido pendiente cuyo plazo paso (aunque la tarea programada aun no haya corrido). */
    Order settle(Order locked) {
        if (OrderModels.REQUESTED.equals(locked.status()) && !locked.expiresAt().isAfter(now())) {
            return move(locked, OrderModels.EXPIRED, ActorType.SYSTEM, null, null);
        }
        return locked;
    }

    /** Aplica la transicion si el estado actual es uno de {@code from}; si no, 409 INVALID_ORDER_TRANSITION. */
    Order transition(Order locked, java.util.Set<String> from, String to, ActorType actor, UUID userId, String reason,
                     String message) {
        Order current = settle(locked);
        if (!from.contains(current.status())) {
            throw new ConflictException(ErrorCodes.INVALID_ORDER_TRANSITION, message,
                    Map.of("status", current.status()));
        }
        return move(current, to, actor, userId, reason);
    }

    private Order move(Order current, String to, ActorType actor, UUID userId, String reason) {
        boolean closing = OrderModels.CLOSED.contains(to);
        Order updated = orders.changeStatus(current.tenantId(), current.id(), to, reason, closing ? now() : null);
        boolean releases = OrderModels.CANCELLED.equals(to) || OrderModels.EXPIRED.equals(to)
                || OrderModels.REJECTED.equals(to);
        if (releases && OrderModels.HOLDING_STOCK.contains(current.status())) {
            stock.release(current.offerId(), current.quantity(), actor, userId);
        }
        Map<String, Object> metadata = new HashMap<>(Map.of("from", current.status(), "status", to));
        if (releases) {
            metadata.put("released_kits", current.quantity());
        }
        audit.record(AuditEvent.of("ORDER_" + to, AuditOutcome.SUCCESS, actor, current.tenantId(), userId,
                "customer_order", current.id(), metadata));
        return updated;
    }
}
