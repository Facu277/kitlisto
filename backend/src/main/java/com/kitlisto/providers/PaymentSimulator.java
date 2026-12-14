package com.kitlisto.providers;

/**
 * Control de la simulacion de pagos (solo local/test/demo): lo implementa unicamente el proveedor fake. Permite que la
 * pantalla de pago simulado elija el resultado de un cobro y resuelva despues un pago pendiente. Un gateway real no lo
 * implementaria: sin este bean, la simulacion no esta disponible.
 */
public interface PaymentSimulator {

    /** Programa el resultado del proximo cobro con esa idempotency key (APPROVED, PENDING o REJECTED). */
    void programOutcome(String idempotencyKey, PaymentProvider.Status status);

    /**
     * Resuelve un pago PENDING como APPROVED, REJECTED o EXPIRED. Idempotente si ya tiene ese estado.
     *
     * @throws IllegalArgumentException si la referencia no existe o el estado pedido no es valido
     * @throws IllegalStateException    si el pago ya se resolvio con otro estado
     */
    PaymentProvider.Result resolvePending(String paymentReference, PaymentProvider.Status status);
}
