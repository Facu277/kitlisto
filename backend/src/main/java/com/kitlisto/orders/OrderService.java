package com.kitlisto.orders;

import com.kitlisto.audit.ActorType;
import com.kitlisto.orders.OrderModels.Order;
import com.kitlisto.orders.OrderModels.OrderDetail;
import com.kitlisto.shared.PageResult;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantTransactional;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Pedidos de la libreria autenticada. Leer y avanzar la preparacion (preparar, listo, entregado): OWNER y STAFF.
 * Confirmar y rechazar: solo OWNER (lo exige la capa web). Al leer, los pedidos pendientes vencidos se vencen.
 */
@Service
@TenantTransactional
public class OrderService {

    private final OrderRepository orders;
    private final OrderLifecycle lifecycle;

    OrderService(OrderRepository orders, OrderLifecycle lifecycle) {
        this.orders = orders;
        this.lifecycle = lifecycle;
    }

    public PageResult<Order> list(String status, int page, int size) {
        TenantContext ctx = TenantContextHolder.require();
        expireStale(ctx);
        return PageResult.of(orders.list(ctx.tenantId(), status, size, (long) page * size), page, size,
                orders.count(ctx.tenantId(), status));
    }

    public OrderDetail get(UUID id) {
        TenantContext ctx = TenantContextHolder.require();
        Order order = orders.findById(ctx.tenantId(), id, false).orElseThrow(ResourceNotFoundException::new);
        if (OrderModels.REQUESTED.equals(order.status()) && !order.expiresAt().isAfter(lifecycle.now())) {
            order = lifecycle.settle(locked(ctx, id));
        }
        return new OrderDetail(order, orders.items(order.id()));
    }

    /**
     * Vence el pedido si es un pendiente cuyo plazo paso. La capa web lo llama ANTES de cada accion, en su propia
     * transaccion: si la accion falla (409) el vencimiento ya quedo guardado y el stock devuelto.
     */
    public void settle(UUID id) {
        TenantContext ctx = TenantContextHolder.require();
        lifecycle.settle(locked(ctx, id));
    }

    public OrderDetail confirm(UUID id) {
        return act(id, Set.of(OrderModels.REQUESTED), OrderModels.CONFIRMED, null,
                "Solo se confirman pedidos pendientes.");
    }

    public OrderDetail reject(UUID id, String reason) {
        return act(id, Set.of(OrderModels.REQUESTED), OrderModels.REJECTED, reason,
                "Solo se rechazan pedidos pendientes.");
    }

    public OrderDetail prepare(UUID id) {
        return act(id, Set.of(OrderModels.CONFIRMED), OrderModels.PREPARING, null,
                "Solo se preparan pedidos confirmados.");
    }

    public OrderDetail ready(UUID id) {
        return act(id, Set.of(OrderModels.CONFIRMED, OrderModels.PREPARING), OrderModels.READY_FOR_PICKUP, null,
                "Solo se marcan listos pedidos confirmados o en preparación.");
    }

    public OrderDetail complete(UUID id) {
        return act(id, Set.of(OrderModels.READY_FOR_PICKUP), OrderModels.COMPLETED, null,
                "Solo se entregan pedidos listos para retirar.");
    }

    private OrderDetail act(UUID id, Set<String> from, String to, String reason, String message) {
        TenantContext ctx = TenantContextHolder.require();
        Order updated = lifecycle.transition(locked(ctx, id), from, to, ActorType.USER, ctx.userId(), reason, message);
        return new OrderDetail(updated, orders.items(updated.id()));
    }

    /** Vence los pendientes de esta libreria cuyo plazo paso (la lista muestra el estado real). */
    private void expireStale(TenantContext ctx) {
        List<Order> pending = orders.list(ctx.tenantId(), OrderModels.REQUESTED, 200, 0);
        for (Order order : pending) {
            if (!order.expiresAt().isAfter(lifecycle.now())) {
                lifecycle.settle(locked(ctx, order.id()));
            }
        }
    }

    private Order locked(TenantContext ctx, UUID id) {
        return orders.findById(ctx.tenantId(), id, true).orElseThrow(ResourceNotFoundException::new);
    }
}
