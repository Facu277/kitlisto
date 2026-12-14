package com.kitlisto.providers.fake;

import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.PaymentProvider;
import com.kitlisto.providers.PaymentProvider.Request;
import com.kitlisto.providers.PaymentProvider.Result;
import com.kitlisto.providers.PaymentProvider.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FakePaymentProviderTest {

    private static final Instant NOW = Instant.parse("2026-03-10T12:00:00Z");

    private final FakePaymentProvider provider = new FakePaymentProvider(Clock.fixed(NOW, ZoneOffset.UTC));

    private static Request request(String key) {
        return new Request(UUID.randomUUID(), new BigDecimal("1500.50"), "ARS", key);
    }

    @Test
    void isAFakeProvider() {
        assertThat(provider).isInstanceOf(FakeProvider.class).isInstanceOf(PaymentProvider.class);
    }

    @Test
    void approvesByDefaultUsingTheInjectedClock() {
        Result result = provider.charge(request("key-1"));

        assertThat(result.status()).isEqualTo(Status.APPROVED);
        assertThat(result.amount()).isEqualByComparingTo("1500.50");
        assertThat(result.currency()).isEqualTo("ARS");
        assertThat(result.processedAt()).isEqualTo(NOW);
        assertThat(result.paymentReference()).startsWith("fakepay_");
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"APPROVED", "PENDING", "REJECTED", "EXPIRED"})
    void returnsTheProgrammedOutcome(Status status) {
        provider.programOutcome("key-" + status, status);

        assertThat(provider.charge(request("key-" + status)).status()).isEqualTo(status);
    }

    @Test
    void refundedSimulatedIsOnlyReachableThroughRefund() {
        assertThatThrownBy(() -> provider.programOutcome("k", Status.REFUNDED_SIMULATED))
                .isInstanceOf(IllegalArgumentException.class);

        Result charged = provider.charge(request("key-refund"));
        Result refunded = provider.refund(charged.paymentReference());

        assertThat(refunded.status()).isEqualTo(Status.REFUNDED_SIMULATED);
        assertThat(refunded.paymentReference()).isEqualTo(charged.paymentReference());
        assertThat(refunded.amount()).isEqualByComparingTo(charged.amount());
    }

    @Test
    void allFiveStatusesAreCovered() {
        assertThat(Status.values()).containsExactlyInAnyOrder(
                Status.APPROVED, Status.PENDING, Status.REJECTED, Status.EXPIRED, Status.REFUNDED_SIMULATED);
    }

    @Test
    void sameIdempotencyKeyReturnsTheSameResultWithoutChargingTwice() {
        Request first = request("key-idem");

        Result a = provider.charge(first);
        Result b = provider.charge(first);

        assertThat(b).isEqualTo(a);
        assertThat(b.paymentReference()).isEqualTo(a.paymentReference());
    }

    @Test
    void differentIdempotencyKeysProduceDifferentPayments() {
        Result a = provider.charge(request("key-a"));
        Result b = provider.charge(request("key-b"));

        assertThat(a.paymentReference()).isNotEqualTo(b.paymentReference());
    }

    @Test
    void programmedOutcomeAppliedOnlyOncePerKey() {
        provider.programOutcome("key-rej", Status.REJECTED);
        Request sameRequest = request("key-rej");
        Result first = provider.charge(sameRequest);
        provider.programOutcome("key-rej", Status.APPROVED);

        assertThat(provider.charge(sameRequest)).isEqualTo(first);
        assertThat(first.status()).isEqualTo(Status.REJECTED);
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"PENDING", "REJECTED", "EXPIRED"})
    void refundOfNonApprovedPaymentIsRejected(Status status) {
        provider.programOutcome("key-" + status, status);
        Result charged = provider.charge(request("key-" + status));

        assertThatThrownBy(() -> provider.refund(charged.paymentReference()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refundOfUnknownOrNullReferenceIsRejected() {
        assertThatThrownBy(() -> provider.refund("fakepay_inexistente"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> provider.refund(null)).isInstanceOf(IllegalArgumentException.class);
    }

    // --- Validaciones del Request ---

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-1", "-0.01", "10.001", "99.999"})
    void invalidAmountsAreRejected(String amount) {
        assertThatThrownBy(() -> new Request(UUID.randomUUID(), new BigDecimal(amount), "ARS", "k"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "1.5", "1.50", "10.500", "1E+3", "999999.99"})
    void validAmountsAreAccepted(String amount) {
        assertThat(new Request(UUID.randomUUID(), new BigDecimal(amount), "ARS", "k").amount())
                .isEqualByComparingTo(amount);
    }

    @ParameterizedTest
    @ValueSource(strings = {"USD", "EUR", "ars", ""})
    void onlyArsIsSupported(String currency) {
        assertThatThrownBy(() -> new Request(UUID.randomUUID(), BigDecimal.TEN, currency, "k"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void idempotencyKeyIsMandatory(String key) {
        assertThatThrownBy(() -> new Request(UUID.randomUUID(), BigDecimal.TEN, "ARS", key))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Request(UUID.randomUUID(), BigDecimal.TEN, "ARS", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nullFieldsAreRejected() {
        assertThatThrownBy(() -> new Request(null, BigDecimal.TEN, "ARS", "k")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Request(UUID.randomUUID(), null, "ARS", "k")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Request(UUID.randomUUID(), BigDecimal.TEN, null, "k")).isInstanceOf(NullPointerException.class);
    }

    // --- Idempotencia estricta, refund idempotente y topes (correcciones post-revision) ---

    @Test
    void resultCarriesTheOrderIdOfTheRequest() {
        Request request = request("key-order");

        assertThat(provider.charge(request).orderId()).isEqualTo(request.orderId());
    }

    @Test
    void sameKeyWithAnotherOrderIsAConflictAndDoesNotChangeTheOriginalPayment() {
        Request original = request("key-conflict");
        Result charged = provider.charge(original);

        Request otherOrder = new Request(UUID.randomUUID(), original.amount(), "ARS", "key-conflict");

        assertThatThrownBy(() -> provider.charge(otherOrder))
                .isInstanceOf(PaymentProvider.IdempotencyConflictException.class);
        assertThat(provider.charge(original)).isEqualTo(charged);
    }

    @Test
    void sameKeyWithAnotherAmountIsAConflict() {
        Request original = request("key-amount");
        provider.charge(original);

        Request otherAmount = new Request(original.orderId(), new BigDecimal("1500.51"), "ARS", "key-amount");

        assertThatThrownBy(() -> provider.charge(otherAmount))
                .isInstanceOf(PaymentProvider.IdempotencyConflictException.class);
    }

    @Test
    void sameKeyAndSameRequestWithEquivalentAmountScaleIsNotAConflict() {
        UUID order = UUID.randomUUID();
        Result a = provider.charge(new Request(order, new BigDecimal("1500.5"), "ARS", "key-scale"));
        Result b = provider.charge(new Request(order, new BigDecimal("1500.50"), "ARS", "key-scale"));

        assertThat(b.paymentReference()).isEqualTo(a.paymentReference());
    }

    @Test
    void conflictMessageDoesNotEchoRequestData() {
        Request original = request("key-msg-secreto");
        provider.charge(original);
        Request other = new Request(UUID.randomUUID(), original.amount(), "ARS", "key-msg-secreto");

        assertThatThrownBy(() -> provider.charge(other))
                .hasMessageNotContaining("key-msg-secreto")
                .hasMessageNotContaining(other.orderId().toString());
    }

    @Test
    void secondRefundIsIdempotentAndReturnsTheSameResult() {
        Result charged = provider.charge(request("key-twice"));

        Result first = provider.refund(charged.paymentReference());
        Result second = provider.refund(charged.paymentReference());

        assertThat(first.status()).isEqualTo(Status.REFUNDED_SIMULATED);
        assertThat(second).isEqualTo(first);
        assertThat(first.orderId()).isEqualTo(charged.orderId());
    }

    @Test
    void chargeWithTheOriginalKeyAfterRefundReflectsRefundedSimulated() {
        Request request = request("key-after-refund");
        Result charged = provider.charge(request);
        provider.refund(charged.paymentReference());

        Result again = provider.charge(request);

        assertThat(again.status()).isEqualTo(Status.REFUNDED_SIMULATED);
        assertThat(again.paymentReference()).isEqualTo(charged.paymentReference());
    }

    @Test
    void chargesAreRejectedOnceTheMemoryCapIsReachedButExistingKeysStillWork() {
        Request first = request("cap-0");
        provider.charge(first);
        for (int i = 1; i < FakePaymentProvider.MAX_ENTRIES; i++) {
            provider.charge(request("cap-" + i));
        }

        assertThatThrownBy(() -> provider.charge(request("cap-overflow")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(provider.charge(first).status()).isEqualTo(Status.APPROVED);
    }

    @Test
    void programmedOutcomesAreCappedToo() {
        for (int i = 0; i < FakePaymentProvider.MAX_ENTRIES; i++) {
            provider.programOutcome("prog-" + i, Status.PENDING);
        }

        assertThatThrownBy(() -> provider.programOutcome("prog-overflow", Status.PENDING))
                .isInstanceOf(IllegalStateException.class);
        provider.programOutcome("prog-0", Status.REJECTED); // reprogramar una existente no crece
    }

    @Test
    void unsupportedCurrencyMessageDoesNotEchoTheClientInput() {
        assertThatThrownBy(() -> new Request(UUID.randomUUID(), BigDecimal.TEN, "XYZ-secreto-42", "k"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("XYZ-secreto-42");
    }

    // --- Sin datos de tarjeta ---

    @Test
    void requestAndResultHaveNoCardDataFields() {
        Set<String> requestFields = componentNames(Request.class);
        Set<String> resultFields = componentNames(Result.class);

        assertThat(requestFields).containsExactlyInAnyOrder("orderId", "amount", "currency", "idempotencyKey");
        assertThat(resultFields).containsExactlyInAnyOrder(
                "paymentReference", "orderId", "status", "amount", "currency", "processedAt");

        List<String> cardTerms = List.of("card", "tarjeta", "pan", "cvv", "cvc", "expir", "holder", "titular", "token");
        for (String field : requestFields) {
            assertThat(cardTerms).as("campo '%s'", field).noneMatch(term -> field.toLowerCase().contains(term));
        }
    }

    private static Set<String> componentNames(Class<? extends Record> type) {
        return Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName).collect(Collectors.toSet());
    }

    @Test
    void pendingPaymentsAreResolvedOnceThroughTheSimulator() {
        assertThat(provider).isInstanceOf(com.kitlisto.providers.PaymentSimulator.class);
        provider.programOutcome("key-pending", Status.PENDING);
        Result pending = provider.charge(request("key-pending"));
        assertThat(pending.status()).isEqualTo(Status.PENDING);

        assertThatThrownBy(() -> provider.resolvePending(pending.paymentReference(), Status.REFUNDED_SIMULATED))
                .isInstanceOf(IllegalArgumentException.class);
        Result approved = provider.resolvePending(pending.paymentReference(), Status.APPROVED);
        assertThat(approved.status()).isEqualTo(Status.APPROVED);
        assertThat(provider.resolvePending(pending.paymentReference(), Status.APPROVED)).isEqualTo(approved);
        assertThatThrownBy(() -> provider.resolvePending(pending.paymentReference(), Status.REJECTED))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> provider.resolvePending("fakepay_inexistente", Status.APPROVED))
                .isInstanceOf(IllegalArgumentException.class);
        // Resuelto como aprobado, se puede reembolsar.
        assertThat(provider.refund(pending.paymentReference()).status()).isEqualTo(Status.REFUNDED_SIMULATED);
    }
}
