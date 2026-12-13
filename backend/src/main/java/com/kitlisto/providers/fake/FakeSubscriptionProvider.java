package com.kitlisto.providers.fake;

import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.SubscriptionProvider;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simula estado y renovación de suscripciones en memoria. No realiza cobros.
 */
public class FakeSubscriptionProvider implements SubscriptionProvider, FakeProvider {

    static final Duration PERIOD = Duration.ofDays(30);

    private final Clock clock;
    private final Map<UUID, Subscription> subscriptions = new ConcurrentHashMap<>();

    public FakeSubscriptionProvider(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Subscription activate(UUID tenantId, String planCode) {
        Objects.requireNonNull(tenantId, "tenantId");
        if (planCode == null || planCode.isBlank()) {
            throw new IllegalArgumentException("planCode es obligatorio");
        }
        Subscription s = new Subscription(tenantId, planCode, Status.ACTIVE, clock.instant().plus(PERIOD));
        subscriptions.put(tenantId, s);
        return s;
    }

    @Override
    public Subscription renew(UUID tenantId) {
        Subscription current = current(tenantId);
        if (current.status() != Status.ACTIVE) {
            throw new IllegalStateException("Solo se renueva una suscripción ACTIVE");
        }
        Subscription renewed = new Subscription(tenantId, current.planCode(), Status.ACTIVE,
                current.currentPeriodEnd().plus(PERIOD));
        subscriptions.put(tenantId, renewed);
        return renewed;
    }

    @Override
    public Subscription cancel(UUID tenantId) {
        Subscription current = current(tenantId);
        Subscription cancelled = new Subscription(tenantId, current.planCode(), Status.CANCELLED,
                current.currentPeriodEnd());
        subscriptions.put(tenantId, cancelled);
        return cancelled;
    }

    @Override
    public Subscription current(UUID tenantId) {
        Objects.requireNonNull(tenantId, "tenantId");
        return subscriptions.getOrDefault(tenantId, new Subscription(tenantId, null, Status.NONE, null));
    }
}
