package com.kitlisto.providers.fake;

import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.SubscriptionProvider;
import com.kitlisto.providers.SubscriptionProvider.Status;
import com.kitlisto.providers.SubscriptionProvider.Subscription;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FakeSubscriptionProviderTest {

    private static final Instant NOW = Instant.parse("2026-01-15T10:00:00Z");

    private final FakeSubscriptionProvider provider = new FakeSubscriptionProvider(Clock.fixed(NOW, ZoneOffset.UTC));
    private final UUID tenant = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Test
    void isAFakeProvider() {
        assertThat(provider).isInstanceOf(FakeProvider.class).isInstanceOf(SubscriptionProvider.class);
    }

    @Test
    void tenantWithoutSubscriptionHasStatusNone() {
        Subscription current = provider.current(tenant);

        assertThat(current.status()).isEqualTo(Status.NONE);
        assertThat(current.planCode()).isNull();
        assertThat(current.currentPeriodEnd()).isNull();
    }

    @Test
    void activateStartsA30DayPeriodFromTheClock() {
        Subscription s = provider.activate(tenant, "basic");

        assertThat(s.status()).isEqualTo(Status.ACTIVE);
        assertThat(s.planCode()).isEqualTo("basic");
        assertThat(s.currentPeriodEnd()).isEqualTo(NOW.plus(FakeSubscriptionProvider.PERIOD));
        assertThat(provider.current(tenant)).isEqualTo(s);
    }

    @Test
    void renewExtendsFromTheCurrentPeriodEnd() {
        provider.activate(tenant, "basic");

        Subscription renewed = provider.renew(tenant);

        assertThat(renewed.status()).isEqualTo(Status.ACTIVE);
        assertThat(renewed.currentPeriodEnd()).isEqualTo(NOW.plus(FakeSubscriptionProvider.PERIOD.multipliedBy(2)));
        assertThat(renewed.planCode()).isEqualTo("basic");
    }

    @Test
    void cancelKeepsPlanAndPeriodEndAndBlocksRenewal() {
        Subscription active = provider.activate(tenant, "basic");

        Subscription cancelled = provider.cancel(tenant);

        assertThat(cancelled.status()).isEqualTo(Status.CANCELLED);
        assertThat(cancelled.planCode()).isEqualTo("basic");
        assertThat(cancelled.currentPeriodEnd()).isEqualTo(active.currentPeriodEnd());
        assertThatThrownBy(() -> provider.renew(tenant)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void renewWithoutSubscriptionIsRejected() {
        assertThatThrownBy(() -> provider.renew(tenant)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void reactivatingACancelledSubscriptionStartsANewPeriod() {
        provider.activate(tenant, "basic");
        provider.cancel(tenant);

        Subscription again = provider.activate(tenant, "plus");

        assertThat(again.status()).isEqualTo(Status.ACTIVE);
        assertThat(again.planCode()).isEqualTo("plus");
        assertThat(again.currentPeriodEnd()).isEqualTo(NOW.plus(FakeSubscriptionProvider.PERIOD));
    }

    @Test
    void subscriptionsAreIsolatedPerTenant() {
        UUID other = UUID.fromString("00000000-0000-0000-0000-000000000002");
        provider.activate(tenant, "basic");

        assertThat(provider.current(other).status()).isEqualTo(Status.NONE);
        provider.activate(other, "plus");
        provider.cancel(other);
        assertThat(provider.current(tenant).status()).isEqualTo(Status.ACTIVE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void planCodeIsMandatory(String planCode) {
        assertThatThrownBy(() -> provider.activate(tenant, planCode)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> provider.activate(tenant, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tenantIdIsMandatory() {
        assertThatThrownBy(() -> provider.activate(null, "basic")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> provider.current(null)).isInstanceOf(NullPointerException.class);
    }
}
