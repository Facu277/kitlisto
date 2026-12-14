package com.kitlisto.providers.fake;

import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.PaymentProvider;
import com.kitlisto.providers.PaymentSimulator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Simula un gateway de pagos en memoria. No abre conexiones ni maneja datos de tarjeta.
 * El resultado por defecto es APPROVED; las pruebas pueden programar otro resultado por idempotency key.
 * Idempotente por key (otra solicitud con la misma key es un conflicto) y con tope de memoria.
 */
public class FakePaymentProvider implements PaymentProvider, PaymentSimulator, FakeProvider {

    private static final Logger log = LoggerFactory.getLogger(FakePaymentProvider.class);

    /** Tope de cobros (y de resultados programados) en memoria; al superarse se rechaza el nuevo. */
    static final int MAX_ENTRIES = 10_000;

    private final Clock clock;
    private final Map<String, Status> programmedOutcomes = new ConcurrentHashMap<>();
    private final Map<String, Charge> byIdempotencyKey = new ConcurrentHashMap<>();
    /** Estado vigente de cada pago; es la única fuente de verdad (el refund lo reemplaza de forma atómica). */
    private final Map<String, Result> byReference = new ConcurrentHashMap<>();
    private final AtomicInteger chargeCount = new AtomicInteger();

    /** Huella de la solicitud original asociada a una idempotency key. */
    private record Charge(UUID orderId, BigDecimal amount, String currency, String paymentReference) {
        boolean matches(Request request) {
            return orderId.equals(request.orderId())
                    && amount.compareTo(request.amount()) == 0
                    && currency.equals(request.currency());
        }
    }

    public FakePaymentProvider(Clock clock) {
        this.clock = clock;
    }

    /** Programa el resultado simulado para una idempotency key. Solo para pruebas y demo. */
    @Override
    public void programOutcome(String idempotencyKey, Status status) {
        if (status == Status.REFUNDED_SIMULATED) {
            throw new IllegalArgumentException("REFUNDED_SIMULATED solo se obtiene con refund()");
        }
        if (programmedOutcomes.size() >= MAX_ENTRIES && !programmedOutcomes.containsKey(idempotencyKey)) {
            throw new IllegalStateException("Límite de resultados simulados alcanzado");
        }
        programmedOutcomes.put(idempotencyKey, status);
    }

    @Override
    public Result charge(Request request) {
        Charge charge = byIdempotencyKey.compute(request.idempotencyKey(), (key, existing) -> {
            if (existing != null) {
                if (!existing.matches(request)) {
                    throw new IdempotencyConflictException();
                }
                return existing;
            }
            if (chargeCount.incrementAndGet() > MAX_ENTRIES) {
                chargeCount.decrementAndGet();
                throw new IllegalStateException("Límite de pagos simulados alcanzado");
            }
            Status status = programmedOutcomes.getOrDefault(key, Status.APPROVED);
            Result result = new Result("fakepay_" + UUID.randomUUID(), request.orderId(), status,
                    request.amount(), request.currency(), clock.instant());
            byReference.put(result.paymentReference(), result);
            log.info("Pago simulado ref={} status={} (sin gateway)", result.paymentReference(), status);
            return new Charge(request.orderId(), request.amount(), request.currency(), result.paymentReference());
        });
        return byReference.get(charge.paymentReference());
    }

    @Override
    public Result refund(String paymentReference) {
        if (paymentReference == null) {
            throw new IllegalArgumentException("Pago simulado inexistente");
        }
        Result refunded = byReference.compute(paymentReference, (reference, current) -> {
            if (current == null) {
                throw new IllegalArgumentException("Pago simulado inexistente");
            }
            if (current.status() == Status.REFUNDED_SIMULATED) {
                return current; // idempotente: el segundo refund devuelve el mismo resultado
            }
            if (current.status() != Status.APPROVED) {
                throw new IllegalStateException("Solo se puede reembolsar un pago APPROVED, estado actual: "
                        + current.status());
            }
            log.info("Reembolso simulado ref={} (sin gateway)", reference);
            return new Result(reference, current.orderId(), Status.REFUNDED_SIMULATED,
                    current.amount(), current.currency(), clock.instant());
        });
        return refunded;
    }

    @Override
    public Result resolvePending(String paymentReference, Status status) {
        if (paymentReference == null) {
            throw new IllegalArgumentException("Pago simulado inexistente");
        }
        if (status != Status.APPROVED && status != Status.REJECTED && status != Status.EXPIRED) {
            throw new IllegalArgumentException("Un pago pendiente solo se resuelve como APPROVED, REJECTED o EXPIRED");
        }
        return byReference.compute(paymentReference, (reference, current) -> {
            if (current == null) {
                throw new IllegalArgumentException("Pago simulado inexistente");
            }
            if (current.status() == status) {
                return current; // idempotente
            }
            if (current.status() != Status.PENDING) {
                throw new IllegalStateException("El pago ya se resolvio: " + current.status());
            }
            log.info("Pago simulado ref={} resuelto status={} (sin gateway)", reference, status);
            return new Result(reference, current.orderId(), status, current.amount(), current.currency(),
                    clock.instant());
        });
    }
}
