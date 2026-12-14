package com.kitlisto.orders.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Limites por IP de los endpoints publicos de pedidos (ventana fija, en memoria y acotada; un solo nodo). Crear
 * pedidos es mas estricto (reservan stock): por defecto 10 cada 10 minutos. Consultar o cancelar con el enlace: 60 por
 * minuto. Con el proxy local todas las peticiones llegan desde la misma IP.
 */
@Component
public class OrderRateLimiter {

    static final int MAX_ENTRIES = 10_000;

    public enum Bucket { CREATE, ACCESS }

    private record Window(Instant start, int count) {
    }

    private final Clock clock;
    private final int createLimit;
    private final Duration createWindow;
    private final int accessPerMinute;
    private final Map<String, Window> byKey = new HashMap<>();

    public OrderRateLimiter(Clock clock,
                            @Value("${kitlisto.orders.create-limit:10}") int createLimit,
                            @Value("${kitlisto.orders.create-window:PT10M}") Duration createWindow,
                            @Value("${kitlisto.orders.access-per-minute:60}") int accessPerMinute) {
        this.clock = clock;
        this.createLimit = createLimit;
        this.createWindow = createWindow;
        this.accessPerMinute = accessPerMinute;
    }

    /** Segundos hasta poder reintentar, o 0 si la peticion se admite (y se cuenta). */
    public synchronized long acquire(Bucket bucket, String ip) {
        int limit = bucket == Bucket.CREATE ? createLimit : accessPerMinute;
        Duration window = bucket == Bucket.CREATE ? createWindow : Duration.ofMinutes(1);
        String key = bucket + "|" + ip;
        Instant now = clock.instant();
        Window current = byKey.get(key);
        if (current == null || !current.start().plus(window).isAfter(now)) {
            if (byKey.size() >= MAX_ENTRIES) {
                Duration longest = createWindow.compareTo(Duration.ofMinutes(1)) > 0 ? createWindow : Duration.ofMinutes(1);
                byKey.entrySet().removeIf(e -> !e.getValue().start().plus(longest).isAfter(now));
                if (byKey.size() >= MAX_ENTRIES) {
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
