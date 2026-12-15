package com.kitlisto.orders.web;

import com.kitlisto.orders.OrderModels;
import com.kitlisto.orders.OrderModels.Created;
import com.kitlisto.orders.OrderModels.Order;
import com.kitlisto.orders.OrderModels.OrderDetail;
import com.kitlisto.orders.OrderModels.OrderItem;
import com.kitlisto.orders.OrderModels.Payment;
import com.kitlisto.shared.SupplyCategory;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Respuestas de pedidos. Dinero como texto. Nunca incluyen tenant, hash del enlace ni clave de idempotencia. */
public final class OrderResponses {

    private OrderResponses() {
    }

    private static String money(BigDecimal value) {
        return value.toPlainString();
    }

    public record PickupResponse(String name, String address, String notes) {
    }

    public record BuyerResponse(String name, String email, String phone) {
    }

    /** Intento de cobro simulado. Sin referencia del proveedor ni datos de tarjeta. */
    public record PaymentResponse(UUID id, String kind, @Schema(type = "string", example = "5000.00") String amount,
                                  String status, Instant createdAt, Instant updatedAt) {
        static PaymentResponse from(Payment p) {
            return new PaymentResponse(p.id(), p.kind(), money(p.amount()), p.status(), p.createdAt(), p.updatedAt());
        }
    }

    /** Lo que se paga al pedir, el saldo en el local y lo efectivamente pagado (aprobado y no reembolsado). */
    public record PaymentSummary(@Schema(type = "string") String payNow, @Schema(type = "string") String payAtStore,
                                 @Schema(type = "string") String paid, List<PaymentResponse> attempts) {
        static PaymentSummary from(OrderDetail d) {
            BigDecimal paid = d.payments().stream().filter(p -> "APPROVED".equals(p.status()))
                    .map(Payment::amount).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
            return new PaymentSummary(money(d.order().payNowAmount()), money(d.order().payAtStoreAmount()),
                    money(paid), d.payments().stream().map(PaymentResponse::from).toList());
        }
    }

    public record OrderItemResponse(int position, SupplyCategory category, String description, boolean mandatory,
                                    int requestedQuantity, String productName, String productBrand,
                                    Integer productQuantity) {
        static OrderItemResponse from(OrderItem i) {
            return new OrderItemResponse(i.position(), i.category(), i.description(), i.mandatory(),
                    i.requestedQuantity(), i.productName(), i.productBrand(), i.productQuantity());
        }
    }

    /** Pedido visto por el comprador (con su enlace). {@code expiresAt} solo mientras espera confirmacion. */
    public record PublicOrderResponse(String code, String status, int quantity, String paymentMethod, String offerTitle,
                                      String sellerName, @Schema(type = "string", example = "25000.00") String unitPrice,
                                      @Schema(type = "string", example = "50000.00") String total, String currency,
                                      String listLabel, PickupResponse pickup, BuyerResponse buyer, Instant createdAt,
                                      Instant expiresAt, boolean cancellable, String rejectReason,
                                      PaymentSummary payment, List<OrderItemResponse> items) {
        public static PublicOrderResponse from(OrderDetail d) {
            Order o = d.order();
            return new PublicOrderResponse(o.code(), o.status(), o.quantity(), o.paymentMethod(), o.offerTitle(),
                    o.sellerName(), money(o.unitPrice()), money(o.total()), o.currency(), o.listLabel(),
                    new PickupResponse(o.storeName(), o.storeAddress(), o.storeNotes()),
                    new BuyerResponse(o.buyer().name(), o.buyer().email(), o.buyer().phone()), o.createdAt(),
                    OrderModels.WITH_DEADLINE.contains(o.status()) ? o.expiresAt() : null,
                    OrderModels.BUYER_CANCELLABLE.contains(o.status()), o.rejectReason(), PaymentSummary.from(d),
                    d.items().stream().map(OrderItemResponse::from).toList());
        }
    }

    /** Pedido recien creado: el enlace privado ({@code accessToken}) solo viaja en esta respuesta. */
    public record CreatedOrderResponse(String accessToken, boolean replayed, PublicOrderResponse order) {
        public static CreatedOrderResponse from(Created c) {
            return new CreatedOrderResponse(c.accessToken(), c.replayed(), PublicOrderResponse.from(c.detail()));
        }

        @Override
        public String toString() {
            return "CreatedOrderResponse[***]";
        }
    }

    public record BookstoreOrderSummary(UUID id, String code, String status, int quantity,
                                        @Schema(type = "string", example = "50000.00") String total, String currency,
                                        String offerTitle, String listLabel, String buyerName, String storeName,
                                        Instant createdAt, Instant expiresAt) {
        public static BookstoreOrderSummary from(Order o) {
            return new BookstoreOrderSummary(o.id(), o.code(), o.status(), o.quantity(), money(o.total()),
                    o.currency(), o.offerTitle(), o.listLabel(), o.buyer().name(), o.storeName(), o.createdAt(),
                    OrderModels.WITH_DEADLINE.contains(o.status()) ? o.expiresAt() : null);
        }
    }

    public record BookstoreOrderDetail(UUID id, String code, String status, int quantity, String paymentMethod,
                                       UUID offerId, String offerTitle,
                                       @Schema(type = "string", example = "25000.00") String unitPrice,
                                       @Schema(type = "string", example = "50000.00") String total, String currency,
                                       String listLabel, PickupResponse pickup, BuyerResponse buyer,
                                       boolean anonymized, String rejectReason, Instant createdAt, Instant updatedAt,
                                       Instant expiresAt, Instant closedAt, PaymentSummary payment,
                                       String whatsappUrl, List<OrderItemResponse> items) {
        public static BookstoreOrderDetail from(OrderDetail d, String whatsappUrl) {
            Order o = d.order();
            return new BookstoreOrderDetail(o.id(), o.code(), o.status(), o.quantity(), o.paymentMethod(), o.offerId(),
                    o.offerTitle(), money(o.unitPrice()), money(o.total()), o.currency(), o.listLabel(),
                    new PickupResponse(o.storeName(), o.storeAddress(), o.storeNotes()),
                    new BuyerResponse(o.buyer().name(), o.buyer().email(), o.buyer().phone()), o.anonymized(),
                    o.rejectReason(), o.createdAt(), o.updatedAt(),
                    OrderModels.WITH_DEADLINE.contains(o.status()) ? o.expiresAt() : null, o.closedAt(),
                    PaymentSummary.from(d), whatsappUrl, d.items().stream().map(OrderItemResponse::from).toList());
        }
    }
}
