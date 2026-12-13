package com.kitlisto.providers;

import java.time.Instant;
import java.util.UUID;

/**
 * Puerto de suscripciones de librerías. En el MVP solo se simula: no hay cobros.
 */
public interface SubscriptionProvider {

    Subscription activate(UUID tenantId, String planCode);

    Subscription renew(UUID tenantId);

    Subscription cancel(UUID tenantId);

    Subscription current(UUID tenantId);

    enum Status { NONE, ACTIVE, CANCELLED }

    record Subscription(UUID tenantId, String planCode, Status status, Instant currentPeriodEnd) {
    }
}
