package com.kitlisto.orders;

import com.kitlisto.shared.SupplyCategory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Modelos de pedidos. Estados segun docs/product (5a usa REQUESTED..COMPLETED, CANCELLED, EXPIRED y REJECTED). */
public final class OrderModels {

    private OrderModels() {
    }

    public static final String REQUESTED = "REQUESTED";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String PREPARING = "PREPARING";
    public static final String READY_FOR_PICKUP = "READY_FOR_PICKUP";
    public static final String COMPLETED = "COMPLETED";
    public static final String CANCELLED = "CANCELLED";
    public static final String EXPIRED = "EXPIRED";
    public static final String REJECTED = "REJECTED";

    public static final Set<String> CLOSED = Set.of(COMPLETED, CANCELLED, EXPIRED, REJECTED);
    /** El comprador puede cancelar antes de que la libreria empiece a preparar. */
    public static final Set<String> BUYER_CANCELLABLE = Set.of(REQUESTED, CONFIRMED);
    /** Estados que retienen stock: al cerrarse por cancelacion, rechazo o vencimiento se devuelve. */
    public static final Set<String> HOLDING_STOCK = Set.of(REQUESTED, CONFIRMED, PREPARING, READY_FOR_PICKUP);

    public static final String PAY_AT_STORE = "PAY_AT_STORE";
    public static final int MAX_QUANTITY = 3;

    /** Datos del adulto responsable (nulos si el pedido fue anonimizado). */
    public record Buyer(String name, String email, String phone) {
    }

    public record OrderItem(int position, SupplyCategory category, String description, boolean mandatory,
                            int requestedQuantity, String productName, String productBrand, Integer productQuantity) {
    }

    /** Pedido con su snapshot. */
    public record Order(UUID id, UUID tenantId, String code, UUID offerId, UUID storeId, String status, int quantity,
                        String paymentMethod, String offerTitle, String sellerName, BigDecimal unitPrice,
                        BigDecimal total, String currency, String listLabel, String storeName, String storeAddress,
                        String storeNotes, Buyer buyer, boolean anonymized, String rejectReason, Instant expiresAt,
                        Instant closedAt, Instant createdAt, Instant updatedAt, String requestHash) {

        public boolean closed() {
            return CLOSED.contains(status);
        }
    }

    public record OrderDetail(Order order, List<OrderItem> items) {
    }

    /** Solicitud del comprador (ya validada en formato por la capa web). */
    public record NewOrder(UUID offerId, UUID storeId, int quantity, String buyerName, String buyerEmail,
                           String buyerPhone, UUID idempotencyKey) {
    }

    /** Pedido creado (o repetido por idempotencia) y su enlace privado: el token solo existe en esta respuesta. */
    public record Created(OrderDetail detail, String accessToken, boolean replayed) {
    }

    /** Pedido pendiente o cerrado visto por el mantenimiento (sin datos personales). */
    record Due(UUID id, UUID tenantId) {
    }
}
