package com.kitlisto.providers.fake;

import com.kitlisto.providers.PaymentProvider;
import com.kitlisto.providers.PaymentProvider.Request;
import com.kitlisto.providers.PaymentProvider.Result;
import com.kitlisto.providers.PaymentProvider.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Criterio 1a-7 / caso 10 bajo concurrencia: la misma idempotency key no cobra dos veces aunque lleguen
 * solicitudes simultaneas, y cada estado simulado se mantiene estable. Tambien verifica que el puerto
 * no tiene ningun metodo que reciba datos de tarjeta.
 */
class FakePaymentConcurrencyTest {

    private static final Instant NOW = Instant.parse("2026-03-10T12:00:00Z");
    private static final int THREADS = 16;

    private final FakePaymentProvider provider = new FakePaymentProvider(Clock.fixed(NOW, ZoneOffset.UTC));

    private static Request request(String key) {
        return new Request(UUID.randomUUID(), new BigDecimal("2500.00"), "ARS", key);
    }

    private static <T> List<T> runConcurrently(int n, Callable<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return task.call();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void simultaneousChargesWithTheSameKeyProduceASinglePayment() throws Exception {
        Request shared = request("clave-compartida");

        List<Result> results = runConcurrently(THREADS, () -> provider.charge(shared));

        assertThat(results.stream().map(Result::paymentReference).collect(Collectors.toSet())).hasSize(1);
        assertThat(results.stream().map(Result::status).collect(Collectors.toSet())).containsExactly(Status.APPROVED);
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"APPROVED", "PENDING", "REJECTED", "EXPIRED"})
    void programmedOutcomeIsStableUnderConcurrency(Status status) throws Exception {
        provider.programOutcome("clave-" + status, status);
        Request shared = request("clave-" + status);

        List<Result> results = runConcurrently(THREADS, () -> provider.charge(shared));

        assertThat(results).allSatisfy(r -> assertThat(r.status()).isEqualTo(status));
        assertThat(results.stream().map(Result::paymentReference).collect(Collectors.toSet())).hasSize(1);
    }

    @Test
    void differentKeysChargedInParallelAreIndependentPayments() throws Exception {
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            keys.add("clave-" + i);
        }
        java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();

        List<Result> results = runConcurrently(THREADS, () -> provider.charge(request(keys.get(next.getAndIncrement()))));

        assertThat(results.stream().map(Result::paymentReference).collect(Collectors.toSet())).hasSize(THREADS);
    }

    /**
     * Antes (BUG-1) refund() hacia get/validar/put sin atomicidad y varios reembolsos simultaneos "tenian exito".
     * Ahora usa compute: la transicion APPROVED -> REFUNDED_SIMULATED ocurre una sola vez y el resto de las
     * llamadas recibe el mismo resultado. Un reloj que avanza en cada lectura delata cualquier segunda transicion.
     */
    @Test
    void concurrentRefundsOfTheSamePaymentTransitionExactlyOnceAndAreIdempotent() throws Exception {
        java.util.concurrent.atomic.AtomicLong ticks = new java.util.concurrent.atomic.AtomicLong();
        Clock advancing = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return NOW.plusMillis(ticks.incrementAndGet());
            }
        };
        FakePaymentProvider ticking = new FakePaymentProvider(advancing);

        for (int round = 0; round < 25; round++) {
            Result charged = ticking.charge(request("clave-refund-" + round));

            List<Result> results = runConcurrently(THREADS, () -> ticking.refund(charged.paymentReference()));

            assertThat(results).as("ronda %d", round)
                    .allSatisfy(r -> assertThat(r.status()).isEqualTo(Status.REFUNDED_SIMULATED));
            assertThat(results.stream().map(Result::processedAt).collect(Collectors.toSet()))
                    .as("una sola transicion de reembolso (ronda %d)", round).hasSize(1);
        }
    }

    @Test
    void chargeWithTheOriginalKeyAfterConcurrentRefundsReflectsRefundedSimulated() throws Exception {
        Request shared = request("clave-mixta");
        Result charged = provider.charge(shared);

        List<Result> results = runConcurrently(THREADS, () -> provider.refund(charged.paymentReference()));
        Result afterwards = provider.charge(shared);

        assertThat(results.stream().map(Result::status).collect(Collectors.toSet()))
                .containsExactly(Status.REFUNDED_SIMULATED);
        assertThat(afterwards.status()).isEqualTo(Status.REFUNDED_SIMULATED);
        assertThat(afterwards.paymentReference()).isEqualTo(charged.paymentReference());
    }

    @Test
    void portHasNoMethodThatReceivesCardDataOrFreeFormPaymentInstruments() {
        List<Method> methods = Arrays.stream(PaymentProvider.class.getMethods())
                .filter(m -> !java.lang.reflect.Modifier.isStatic(m.getModifiers())).toList();

        assertThat(methods).extracting(Method::getName).containsExactlyInAnyOrder("charge", "refund");
        for (Method method : methods) {
            for (Class<?> parameter : method.getParameterTypes()) {
                assertThat(parameter).as(method.getName()).isIn(Request.class, String.class);
            }
        }
        assertThat(Arrays.stream(FakePaymentProvider.class.getDeclaredMethods())
                .filter(m -> java.lang.reflect.Modifier.isPublic(m.getModifiers()))
                .map(Method::getName)).containsExactlyInAnyOrder("charge", "refund", "programOutcome",
                        "resolvePending");
        // El control de la simulacion solo recibe una clave/referencia y un estado: nunca datos de pago.
        for (Method method : com.kitlisto.providers.PaymentSimulator.class.getMethods()) {
            for (Class<?> parameter : method.getParameterTypes()) {
                assertThat(parameter).as(method.getName()).isIn(String.class, PaymentProvider.Status.class);
            }
        }
    }
}
