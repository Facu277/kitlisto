package com.kitlisto.orders.web;

import com.kitlisto.orders.web.OrderRateLimiter.Bucket;
import com.kitlisto.testsupport.MutableClock;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class OrderRateLimiterTest {

    @Test
    void creationAndAccessHaveSeparateWindowsPerIp() {
        Instant start = Instant.parse("2027-02-01T10:00:00Z");
        OrderRateLimiter limiter = new OrderRateLimiter(Clock.fixed(start, ZoneOffset.UTC), 2, Duration.ofMinutes(10), 3, 5, 20);
        assertThat(limiter.acquire(Bucket.CREATE, "10.0.0.1")).isZero();
        assertThat(limiter.acquire(Bucket.CREATE, "10.0.0.1")).isZero();
        assertThat(limiter.acquire(Bucket.CREATE, "10.0.0.1")).isEqualTo(600);
        assertThat(limiter.acquire(Bucket.CREATE, "10.0.0.2")).as("otra IP").isZero();
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.acquire(Bucket.ACCESS, "10.0.0.1")).as("consultar no consume pedidos").isZero();
        }
        assertThat(limiter.acquire(Bucket.ACCESS, "10.0.0.1")).isEqualTo(60);
    }

    @Test
    void windowResetsAfterItsDuration() {
        MutableClock clock = new MutableClock(Instant.parse("2027-02-01T10:00:00Z"));
        OrderRateLimiter limiter = new OrderRateLimiter(clock, 1, Duration.ofMinutes(10), 1, 5, 20);
        assertThat(limiter.acquire(Bucket.CREATE, "ip")).isZero();
        clock.advance(Duration.ofMinutes(9));
        assertThat(limiter.acquire(Bucket.CREATE, "ip")).isEqualTo(60);
        clock.advance(Duration.ofMinutes(1));
        assertThat(limiter.acquire(Bucket.CREATE, "ip")).isZero();
    }
}
