package com.kitlisto.marketplace.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Limite de lecturas del portal por IP: ventana fija de un minuto, en memoria y acotada (un solo nodo). Protege la
 * base de rafagas anonimas; no es un control de acceso. Con el proxy local todas las peticiones llegan desde la
 * misma IP: el limite por defecto es holgado.
 */
@Component
public class MarketplaceRateLimiter {

    static final Duration WINDOW = Duration.ofMinutes(1);
    static final int MAX_ENTRIES = 10_000;

    private record Window(Instant start, int count) {
    }

    private final Clock clock;
    private final int perMinute;
    private final Map<String, Window> byKey = new HashMap<>();

    public MarketplaceRateLimiter(Clock clock,
                                  @Value("${kitlisto.marketplace.requests-per-minute:300}") int perMinute) {
        this.clock = clock;
        this.perMinute = perMinute;
    }

    /** Segundos hasta poder reintentar, o 0 si la peticion se admite (y se cuenta). */
    public synchronized long acquire(String key) {
        Instant now = clock.instant();
        Window window = byKey.get(key);
        if (window == null || !window.start().plus(WINDOW).isAfter(now)) {
            if (byKey.size() >= MAX_ENTRIES) {
                byKey.entrySet().removeIf(e -> !e.getValue().start().plus(WINDOW).isAfter(now));
                if (byKey.size() >= MAX_ENTRIES) {
                    return 1; // saturado: rechazar antes que crecer sin limite
                }
            }
            byKey.put(key, new Window(now, 1));
            return 0;
        }
        if (window.count() >= perMinute) {
            return Math.max(1, Duration.between(now, window.start().plus(WINDOW)).toSeconds());
        }
        byKey.put(key, new Window(window.start(), window.count() + 1));
        return 0;
    }
}
