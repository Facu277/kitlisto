package com.kitlisto.orders;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.offers.OfferStockLedger;
import com.kitlisto.orders.OrderModels.Order;
import com.kitlisto.orders.OrderModels.OrderDetail;
import com.kitlisto.orders.OrderModels.Payment;
import com.kitlisto.providers.PaymentProvider;
import com.kitlisto.providers.PaymentSimulator;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Reglas de transicion comunes (libreria, comprador y mantenimiento). Se une a la transaccion de quien llama, ya
 * fijada al tenant del pedido y con el pedido bloqueado. Cerrar por cancelacion, rechazo o vencimiento devuelve el stock
 * y reembolsa todo lo pagado (reembolso simulado); un pago pendiente se da por vencido. La auditoria nunca lleva nombre
 * ni contacto.
 *
 * <p>El reembolso se pide al proveedor dentro de la transaccion. Con el proveedor fake (en memoria) no hay riesgo; con
 * un gateway real haria falta una cola de reintentos (outbox) para no reembolsar algo cuya transaccion se deshace.
 */
@Component
class OrderLifecycle {

    /** Plazo para que la libreria confirme o rechace (decision de producto). */
    static final Duration CONFIRMATION_WINDOW = Duration.ofHours(48);

    private final OrderRepository orders;
    private final OfferStockLedger stock;
    private final PaymentProvider payments;
    private final ObjectProvider<PaymentSimulator> simulator;
    private final AuditLog audit;
    private final Clock clock;
    private final Duration paymentWindow;
    private final OrderNotifier notifier;

    OrderLifecycle(OrderRepository orders, OfferStockLedger stock, PaymentProvider payments,
                   ObjectProvider<PaymentSimulator> simulator, AuditLog audit, Clock clock,
                   @Value("${kitlisto.orders.payment-window:PT10M}") Duration paymentWindow, OrderNotifier notifier) {
        this.notifier = notifier;
        this.orders = orders;
        this.stock = stock;
        this.payments = payments;
        this.simulator = simulator;
        this.audit = audit;
        this.clock = clock;
        this.paymentWindow = paymentWindow;
    }

    Instant now() {
        return clock.instant();
    }

    Duration paymentWindow() {
        return paymentWindow;
    }

    OrderDetail detail(Order order) {
        return new OrderDetail(order, orders.items(order.id()), orders.payments(order.id()));
    }

    /** Vence un pedido con plazo vencido (pago o confirmacion) aunque la tarea programada aun no haya corrido. */
    Order settle(Order locked) {
        if (locked.overdue(now())) {
            return move(locked, OrderModels.EXPIRED, ActorType.SYSTEM, null, null);
        }
        return locked;
    }

    /** Aplica la transicion si el estado actual es uno de {@code from}; si no, 409 INVALID_ORDER_TRANSITION. */
    Order transition(Order locked, Set<String> from, String to, ActorType actor, UUID userId, String reason,
                     String message) {
        Order current = settle(locked);
        if (!from.contains(current.status())) {
            throw new ConflictException(ErrorCodes.INVALID_ORDER_TRANSITION, message,
                    Map.of("status", current.status()));
        }
        return move(current, to, actor, userId, reason);
    }

    /** Pago aprobado de un pedido que lo esperaba: pasa a esperar la confirmacion de la libreria (48 h). */
    Order paid(Order locked, ActorType actor) {
        Order updated = orders.awaitConfirmation(locked.tenantId(), locked.id(), now().plus(CONFIRMATION_WINDOW));
        audit.record(AuditEvent.of("ORDER_" + OrderModels.REQUESTED, AuditOutcome.SUCCESS, actor, locked.tenantId(),
                null, "customer_order", locked.id(), Map.of("from", locked.status(), "status", OrderModels.REQUESTED)));
        return updated;
    }

    /** Reembolsa un pago aprobado (idempotente en el proveedor) y lo registra. */
    Payment refund(Order order, Payment payment, ActorType actor, UUID userId) {
        PaymentProvider.Result result = payments.refund(payment.providerReference());
        Payment updated = orders.updatePayment(order.tenantId(), payment.id(), result.status().name(), now());
        audit.record(AuditEvent.of("PAYMENT_REFUNDED", AuditOutcome.SUCCESS, actor, order.tenantId(), userId,
                "order_payment", payment.id(), Map.of("kind", payment.kind(), "amount", payment.amount())));
        return updated;
    }

    private Order move(Order current, String to, ActorType actor, UUID userId, String reason) {
        boolean closing = OrderModels.CLOSED.contains(to);
        Order updated = orders.changeStatus(current.tenantId(), current.id(), to, reason, closing ? now() : null);
        boolean releases = OrderModels.CANCELLED.equals(to) || OrderModels.EXPIRED.equals(to)
                || OrderModels.REJECTED.equals(to);
        if (releases && OrderModels.HOLDING_STOCK.contains(current.status())) {
            stock.release(current.offerId(), current.quantity(), actor, userId);
        }
        if (releases) {
            settlePayments(current, actor, userId);
        }
        Map<String, Object> metadata = new HashMap<>(Map.of("from", current.status(), "status", to));
        if (releases) {
            metadata.put("released_kits", current.quantity());
        }
        audit.record(AuditEvent.of("ORDER_" + to, AuditOutcome.SUCCESS, actor, current.tenantId(), userId,
                "customer_order", current.id(), metadata));
        notifier.statusChanged(current, to);
        return updated;
    }

    /** Al cerrar: reembolsa lo aprobado y da por vencido lo pendiente. */
    private void settlePayments(Order order, ActorType actor, UUID userId) {
        for (Payment payment : orders.payments(order.id())) {
            if (PaymentProvider.Status.APPROVED.name().equals(payment.status())) {
                refund(order, payment, actor, userId);
            } else if (PaymentProvider.Status.PENDING.name().equals(payment.status())) {
                PaymentSimulator sim = simulator.getIfAvailable();
                if (sim != null) {
                    sim.resolvePending(payment.providerReference(), PaymentProvider.Status.EXPIRED);
                }
                orders.updatePayment(order.tenantId(), payment.id(), PaymentProvider.Status.EXPIRED.name(), null);
            }
        }
    }
}
