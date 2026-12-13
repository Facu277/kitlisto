package com.kitlisto.providers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Puerto de cobro. Nunca recibe ni almacena datos de tarjeta: solo referencia de pedido, monto y moneda.
 */
public interface PaymentProvider {

    /**
     * Cobra de forma idempotente: la misma {@code idempotencyKey} con la misma solicitud devuelve el mismo
     * pago (con su estado actual, p. ej. {@code REFUNDED_SIMULATED} si ya fue reembolsado).
     *
     * @throws IdempotencyConflictException si la clave ya se usó con otro pedido, monto o moneda
     */
    Result charge(Request request);

    /**
     * Reembolsa un pago {@code APPROVED}. Es idempotente: reembolsar un pago ya reembolsado devuelve el mismo
     * resultado {@code REFUNDED_SIMULATED} sin error.
     *
     * @throws IllegalArgumentException si la referencia no existe
     * @throws IllegalStateException    si el pago no está APPROVED ni REFUNDED_SIMULATED
     */
    Result refund(String paymentReference);

    enum Status { APPROVED, PENDING, REJECTED, EXPIRED, REFUNDED_SIMULATED }

    /**
     * @param idempotencyKey misma clave = mismo resultado, sin cobrar dos veces.
     */
    record Request(UUID orderId, BigDecimal amount, String currency, String idempotencyKey) {
        public Request {
            Objects.requireNonNull(orderId, "orderId");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(currency, "currency");
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                throw new IllegalArgumentException("idempotencyKey es obligatorio");
            }
            if (amount.signum() <= 0) {
                throw new IllegalArgumentException("El monto debe ser mayor a cero");
            }
            if (amount.stripTrailingZeros().scale() > 2) {
                throw new IllegalArgumentException("El monto admite como máximo 2 decimales");
            }
            if (!"ARS".equals(currency)) {
                throw new IllegalArgumentException("Moneda no soportada en el MVP (solo ARS)");
            }
        }
    }

    record Result(String paymentReference, UUID orderId, Status status, BigDecimal amount, String currency,
                  Instant processedAt) {
    }

    /**
     * La idempotency key ya fue usada con un pedido, monto o moneda distintos. Se reporta como conflicto
     * (equivalente a HTTP 409) y no se procesa nada. El mensaje no repite datos de la solicitud.
     */
    class IdempotencyConflictException extends RuntimeException {
        public IdempotencyConflictException() {
            super("La idempotency key ya fue usada con una solicitud de cobro distinta");
        }
    }
}
