package com.kitlisto.orders.web;

import com.kitlisto.shared.SafeText;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Cuerpos de pedidos. Sin tenant, precio, total ni estado: los fija el servidor (propiedad desconocida = 400). Nunca
 * datos de alumnos. {@code toString} oculta los datos personales.
 */
public final class OrderRequests {

    private OrderRequests() {
    }

    /** Datos minimos del adulto responsable: nombre y al menos uno de email o telefono. */
    public record CreateOrderRequest(@NotNull UUID offerId,
                                     @NotNull UUID storeId,
                                     @Min(1) @Max(3) int quantity,
                                     @Pattern(regexp = "PAY_AT_STORE|DEPOSIT|ONLINE") String paymentMethod,
                                     @NotBlank @Size(max = 80) @SafeText String buyerName,
                                     @Size(max = 254) @SafeText String buyerEmail,
                                     @Size(max = 20) @SafeText String buyerPhone,
                                     @AssertTrue(message = "debe aceptar las condiciones de la reserva") boolean acceptTerms) {

        @Override
        public String toString() {
            return "CreateOrderRequest[***]";
        }
    }

    /** Resultado elegido en la pantalla de pago simulado (solo local/test/demo). Sin datos de tarjeta. */
    public record SimulatedPaymentRequest(@NotNull @Pattern(regexp = "APPROVED|REJECTED|PENDING") String outcome) {
    }

    /** Resolucion de un pago simulado pendiente. */
    public record ResolvePaymentRequest(@NotNull @Pattern(regexp = "APPROVED|REJECTED") String outcome) {
    }

    /** Reenvio del enlace privado: codigo del pedido y el email que se dejo al pedir. */
    public record ResendLinkRequest(@NotBlank @Size(max = 11) String code,
                                    @NotBlank @Size(max = 254) @SafeText String email) {

        @Override
        public String toString() {
            return "ResendLinkRequest[***]";
        }
    }

    public record RejectOrderRequest(@Size(max = 300) @SafeText String reason) {

        @Override
        public String toString() {
            return "RejectOrderRequest[***]";
        }
    }
}
