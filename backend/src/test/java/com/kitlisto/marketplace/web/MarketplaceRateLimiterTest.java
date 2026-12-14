package com.kitlisto.marketplace.web;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class MarketplaceRateLimiterTest {

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-14T12:00:00Z"));
    private final Clock clock = new Clock() {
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
            return now.get();
        }
    };

    @Test
    void admitsUpToTheLimitPerKeyAndWindow() {
        MarketplaceRateLimiter limiter = new MarketplaceRateLimiter(clock, 3);
        assertThat(limiter.acquire("a")).isZero();
        assertThat(limiter.acquire("a")).isZero();
        assertThat(limiter.acquire("a")).isZero();
        assertThat(limiter.acquire("a")).as("cuarta en la ventana").isEqualTo(60);
        assertThat(limiter.acquire("b")).as("otra IP no se ve afectada").isZero();

        now.set(now.get().plus(Duration.ofSeconds(45)));
        assertThat(limiter.acquire("a")).isEqualTo(15);
        now.set(now.get().plus(Duration.ofSeconds(15)));
        assertThat(limiter.acquire("a")).as("ventana nueva").isZero();
    }
}
