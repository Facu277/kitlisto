package com.kitlisto.orders;

import com.kitlisto.orders.OrderModels.Order;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.ScopedTransactions;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Lectura minima de un pedido para otros modulos (mensajeria): a que libreria pertenece, su estado y el contacto para
 * avisos. No expone el hash del enlace ni permite cambiar el pedido.
 */
@Component
public class OrderAccess {

    /** Datos del pedido que necesita la mensajeria. {@code buyerEmail} es null si no dejo email o fue anonimizado. */
    public record OrderRef(UUID tenantId, UUID orderId, UUID offerId, String code, String status, Instant closedAt,
                           String buyerEmail, boolean anonymized) {

        public boolean closed() {
            return OrderModels.CLOSED.contains(status);
        }
    }

    private final ScopedTransactions scopes;
    private final OrderRepository orders;

    OrderAccess(ScopedTransactions scopes, OrderRepository orders) {
        this.scopes = scopes;
        this.orders = orders;
    }

    /** Pedido del enlace privado (transaccion propia en modo enlace). Vacio si el enlace no existe o es invalido. */
    public Optional<OrderRef> byToken(String token) {
        if (!OrderTokens.wellFormed(token)) {
            return Optional.empty();
        }
        String hash = OrderTokens.hash(token);
        return scopes.withOrderToken(hash, () -> orders.findByTokenHash(hash).map(OrderAccess::ref));
    }

    /** Pedido de la libreria de la transaccion actual (ya fijada al tenant). 404 si no es suyo o no existe. */
    public OrderRef inBoundTenant(UUID orderId) {
        UUID tenantId = scopes.requireBoundTenant();
        return orders.findById(tenantId, orderId, false).map(OrderAccess::ref)
                .orElseThrow(ResourceNotFoundException::new);
    }

    private static OrderRef ref(Order o) {
        return new OrderRef(o.tenantId(), o.id(), o.offerId(), o.code(), o.status(), o.closedAt(), o.buyer().email(),
                o.anonymized());
    }
}
