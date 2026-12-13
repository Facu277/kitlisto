package com.kitlisto.identity.ratelimit;

import com.kitlisto.testsupport.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class LoginRateLimiterTest {

    private MutableClock clock;
    private LoginRateLimiter limiter;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        limiter = new LoginRateLimiter(clock);
    }

    /** Un intento completo que termina en fallo (check reserva; recordFailure lo convierte). */
    private LoginRateLimiter.Decision failedAttempt(String ip, String account) {
        LoginRateLimiter.Decision decision = limiter.check(ip, account);
        if (decision.allowed()) {
            limiter.recordFailure(ip, account);
        }
        return decision;
    }

    @Test
    void accountIsBlockedAfterFiveFailuresEvenForDifferentIps() {
        for (int i = 0; i < 5; i++) {
            assertThat(failedAttempt("10.0.0." + i, "ana@example.test").allowed()).isTrue();
        }

        LoginRateLimiter.Decision decision = limiter.check("10.0.0.77", "ana@example.test");
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.scope()).isEqualTo(LoginRateLimiter.Scope.ACCOUNT);
        assertThat(decision.retryAfterSeconds()).isBetween(1L, 900L);
        assertThat(limiter.check("10.0.0.77", "otra@example.test").allowed()).isTrue();
    }

    @Test
    void accountBlockLastsFifteenMinutes() {
        for (int i = 0; i < 5; i++) {
            failedAttempt("10.0.0.1", "ana@example.test");
        }
        clock.advance(Duration.ofMinutes(14));
        assertThat(limiter.check("10.0.0.2", "ana@example.test").allowed()).isFalse();
        clock.advance(Duration.ofMinutes(2));
        assertThat(limiter.check("10.0.0.2", "ana@example.test").allowed()).isTrue();
    }

    @Test
    void successResetsTheAccountCounter() {
        for (int i = 0; i < 4; i++) {
            failedAttempt("10.0.0.1", "ana@example.test");
        }
        assertThat(limiter.check("10.0.0.1", "ana@example.test").allowed()).isTrue();
        limiter.recordSuccess("10.0.0.1", "ana@example.test");
        for (int i = 0; i < 4; i++) {
            assertThat(failedAttempt("10.0.0.1", "ana@example.test").allowed()).isTrue();
        }
    }

    @Test
    void ipIsBlockedAfterTwentyFailuresAcrossAccounts() {
        for (int i = 0; i < 20; i++) {
            assertThat(failedAttempt("10.0.0.1", "user" + i + "@example.test").allowed()).isTrue();
        }
        LoginRateLimiter.Decision decision = limiter.check("10.0.0.1", "nuevo@example.test");
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.scope()).isEqualTo(LoginRateLimiter.Scope.IP);
        assertThat(limiter.check("10.0.0.2", "nuevo@example.test").allowed()).isTrue();

        clock.advance(Duration.ofMinutes(16));
        assertThat(limiter.check("10.0.0.1", "nuevo@example.test").allowed()).isTrue();
    }

    @Test
    void failuresOutsideTheWindowDoNotAccumulate() {
        for (int i = 0; i < 4; i++) {
            failedAttempt("10.0.0.1", "ana@example.test");
        }
        clock.advance(Duration.ofMinutes(16));
        failedAttempt("10.0.0.1", "ana@example.test");
        assertThat(limiter.check("10.0.0.1", "ana@example.test").allowed()).isTrue();
    }

    @Test
    void inFlightAttemptsCountAgainstTheLimitBeforeAnyFailureIsRecorded() {
        // 5 intentos admitidos y todavia sin resolver: el sexto ya no se admite (no hay bloqueo, solo reserva)
        for (int i = 0; i < 5; i++) {
            assertThat(limiter.check("10.0.0." + i, "ana@example.test").allowed()).isTrue();
        }
        LoginRateLimiter.Decision sixth = limiter.check("10.0.0.9", "ana@example.test");
        assertThat(sixth.allowed()).isFalse();
        assertThat(sixth.auditable()).as("un rechazo por intentos en vuelo no se audita").isFalse();

        // Si uno termina con exito la reserva se libera y se resetea la cuenta
        limiter.recordSuccess("10.0.0.0", "ana@example.test");
        assertThat(limiter.check("10.0.0.9", "ana@example.test").allowed()).isTrue();
    }

    @Test
    void releaseFreesAReservationWithoutCountingAFailure() {
        for (int i = 0; i < 5; i++) {
            limiter.check("10.0.0.1", "ana@example.test");
            limiter.release("10.0.0.1", "ana@example.test");
        }
        assertThat(limiter.check("10.0.0.1", "ana@example.test").allowed()).isTrue();
        assertThat(limiter.trackedAccounts()).isEqualTo(1);
    }

    @Test
    void idleEntriesAreNotRetainedAfterRelease() {
        limiter.check("10.0.0.1", "ana@example.test");
        limiter.release("10.0.0.1", "ana@example.test");
        assertThat(limiter.trackedAccounts()).isZero();
        assertThat(limiter.trackedIps()).isZero();
    }

    @Test
    void blockRejectionIsAuditableOnlyOncePerBlockWindow() {
        for (int i = 0; i < 5; i++) {
            failedAttempt("10.0.0.1", "ana@example.test");
        }
        List<Boolean> auditable = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            auditable.add(limiter.check("10.0.0." + i, "ana@example.test").auditable());
        }
        assertThat(auditable).containsExactly(true, false, false, false, false, false, false, false, false, false);

        clock.advance(Duration.ofMinutes(16)); // nueva ventana: vuelve a poder bloquearse y auditarse una vez
        for (int i = 0; i < 5; i++) {
            failedAttempt("10.0.0.1", "ana@example.test");
        }
        assertThat(limiter.check("10.0.0.1", "ana@example.test").auditable()).isTrue();
        assertThat(limiter.check("10.0.0.1", "ana@example.test").auditable()).isFalse();
    }

    @Test
    void ipBlockRejectionIsAuditableOnlyOnce() {
        for (int i = 0; i < 20; i++) {
            failedAttempt("10.0.0.1", "u" + i + "@example.test");
        }
        assertThat(limiter.check("10.0.0.1", "x@example.test").auditable()).isTrue();
        assertThat(limiter.check("10.0.0.1", "y@example.test").auditable()).isFalse();
    }

    @Test
    void fiftyParallelAttemptsOnOneAccountAdmitAtMostFiveVerifications() throws Exception {
        int threads = 50;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger verifications = new AtomicInteger();
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Callable<Boolean> attempt = () -> {
                start.await();
                LoginRateLimiter.Decision decision = limiter.check("10.0.0.1", "victima@example.test");
                if (!decision.allowed()) {
                    return false;
                }
                verifications.incrementAndGet();      // aqui iria Argon2: es lo que se debe acotar
                Thread.sleep(20);                     // el fallo se registra recien despues del hashing
                limiter.recordFailure("10.0.0.1", "victima@example.test");
                return true;
            };
            results.add(pool.submit(attempt));
        }
        start.countDown();
        for (Future<Boolean> result : results) {
            result.get();
        }
        pool.shutdown();

        assertThat(verifications.get()).isLessThanOrEqualTo(LoginRateLimiter.ACCOUNT_MAX_FAILURES);
        assertThat(limiter.check("10.0.0.2", "victima@example.test").allowed()).as("cuenta bloqueada").isFalse();
    }

    @Test
    void ipLimitAlsoHoldsUnderParallelLoadAcrossAccounts() throws Exception {
        int threads = 60;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger verifications = new AtomicInteger();
        List<Future<?>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            String account = "user" + i + "@example.test";
            results.add(pool.submit(() -> {
                start.await();
                if (limiter.check("10.0.0.1", account).allowed()) {
                    verifications.incrementAndGet();
                    Thread.sleep(10);
                    limiter.recordFailure("10.0.0.1", account);
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> result : results) {
            result.get();
        }
        pool.shutdown();

        assertThat(verifications.get()).isLessThanOrEqualTo(LoginRateLimiter.IP_MAX_FAILURES);
    }

    @Test
    void trackedEntriesAreBounded() {
        for (int i = 0; i < LoginRateLimiter.MAX_ENTRIES + 500; i++) {
            failedAttempt("ip-" + i, "user" + i + "@example.test");
        }
        assertThat(limiter.trackedIps()).isLessThanOrEqualTo(LoginRateLimiter.MAX_ENTRIES);
        assertThat(limiter.trackedAccounts()).isLessThanOrEqualTo(LoginRateLimiter.MAX_ENTRIES);
    }

    @Test
    void blockedAccountsSurviveEvictionPressureFromNonBlockedOnes() {
        for (int i = 0; i < 5; i++) {
            failedAttempt("10.0.0.1", "victima@example.test");
        }
        for (int i = 0; i < LoginRateLimiter.MAX_ENTRIES + 100; i++) {
            clock.advance(Duration.ofMillis(1));
            failedAttempt("ip-" + i, "ruido" + i + "@example.test");
        }
        assertThat(limiter.check("10.9.9.9", "victima@example.test").allowed()).isFalse();
    }
}
