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
 * minuto. Reenviar el enlace: 5 cada 10 minutos. Escribir mensajes: 20 cada 10 minutos. Con el proxy local todas las peticiones llegan desde la misma IP.
 */
@Component
public class OrderRateLimiter {

    static final int MAX_ENTRIES = 10_000;

    public enum Bucket { CREATE, ACCESS, RESEND, MESSAGE }

    private static final Duration TEN_MINUTES = Duration.ofMinutes(10);

    private record Window(Instant start, int count) {
    }

    private final Clock clock;
    private final int createLimit;
    private final Duration createWindow;
    private final int accessPerMinute;
    private final int resendLimit;
    private final int messageLimit;
    private final Map<String, Window> byKey = new HashMap<>();

    public OrderRateLimiter(Clock clock,
                            @Value("${kitlisto.orders.create-limit:10}") int createLimit,
                            @Value("${kitlisto.orders.create-window:PT10M}") Duration createWindow,
                            @Value("${kitlisto.orders.access-per-minute:60}") int accessPerMinute,
                            @Value("${kitlisto.orders.resend-limit:5}") int resendLimit,
                            @Value("${kitlisto.orders.message-limit:20}") int messageLimit) {
        this.resendLimit = resendLimit;
        this.messageLimit = messageLimit;
        this.clock = clock;
        this.createLimit = createLimit;
        this.createWindow = createWindow;
        this.accessPerMinute = accessPerMinute;
    }

    /** Segundos hasta poder reintentar, o 0 si la peticion se admite (y se cuenta). */
    public synchronized long acquire(Bucket bucket, String ip) {
        int limit = switch (bucket) {
            case CREATE -> createLimit;
            case ACCESS -> accessPerMinute;
            case RESEND -> resendLimit;
            case MESSAGE -> messageLimit;
        };
        Duration window = switch (bucket) {
            case CREATE -> createWindow;
            case ACCESS -> Duration.ofMinutes(1);
            case RESEND, MESSAGE -> TEN_MINUTES;
        };
        String key = bucket + "|" + ip;
        Instant now = clock.instant();
        Window current = byKey.get(key);
        if (current == null || !current.start().plus(window).isAfter(now)) {
            if (byKey.size() >= MAX_ENTRIES) {
                Duration longest = createWindow.compareTo(TEN_MINUTES) > 0 ? createWindow : TEN_MINUTES;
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
