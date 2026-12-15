package com.kitlisto.shared;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Limite de ventana fija en memoria, acotado (un solo nodo). Las claves son opacas para quien llama (p. ej. bucket|ip);
 * nunca se registran.
 */
public final class FixedWindowLimiter {

    private record Window(Instant start, int count) {
    }

    private final Clock clock;
    private final int maxEntries;
    private final Duration longestWindow;
    private final Map<String, Window> byKey = new HashMap<>();

    public FixedWindowLimiter(Clock clock, int maxEntries, Duration longestWindow) {
        this.clock = clock;
        this.maxEntries = maxEntries;
        this.longestWindow = longestWindow;
    }

    /** Segundos hasta poder reintentar, o 0 si se admite (y se cuenta). */
    public synchronized long acquire(String key, int limit, Duration window) {
        Instant now = clock.instant();
        Window current = byKey.get(key);
        if (current == null || !current.start().plus(window).isAfter(now)) {
            if (byKey.size() >= maxEntries) {
                byKey.entrySet().removeIf(e -> !e.getValue().start().plus(longestWindow).isAfter(now));
                if (byKey.size() >= maxEntries) {
                    return 1;
                }
            }
            byKey.put(key, new Window(now, 1));
            return 0;
        }
        if (current.count() >= limit) {
            return Math.max(1, Duration.between(now, current.start().plus(window)).toSeconds());
        }
        byKey.put(key, new Window(current.start(), current.count() + 1));
        return 0;
    }
}
