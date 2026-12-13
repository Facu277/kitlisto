package com.kitlisto.identity.ratelimit;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Limitador de intentos de login en memoria con tamano acotado (un solo nodo en 1b).
 *
 * <p>IP: 20 fallos / 15 min. Cuenta (email normalizado, exista o no): 5 fallos / 15 min y luego bloqueo de 15 min,
 * incluso con la contrasena correcta. El exito resetea la cuenta. Usa el Clock inyectable.
 *
 * <p>Reserva atomica: {@link #check} reserva un intento (en vuelo) bajo el mismo candado que evalua los limites, para
 * la cuenta y la IP. Un intento admitido DEBE terminar con {@link #recordFailure}, {@link #recordSuccess} o
 * {@link #release}. Los intentos en vuelo cuentan contra el limite: con N solicitudes paralelas contra una cuenta
 * nunca se verifican mas de 5 contrasenas (sin esto, una rafaga paralela superaria el limite antes de registrar fallos).
 *
 * <p>Limite conocido: bloquear por cuenta permite a un atacante bloquear a un usuario concreto (DoS dirigido);
 * es el compromiso aceptado para 1b.
 */
@Component
public class LoginRateLimiter {

    public static final int IP_MAX_FAILURES = 20;
    public static final int ACCOUNT_MAX_FAILURES = 5;
    public static final Duration WINDOW = Duration.ofMinutes(15);
    public static final Duration ACCOUNT_BLOCK = Duration.ofMinutes(15);
    static final int MAX_ENTRIES = 10_000;
    private static final long IN_FLIGHT_RETRY_SECONDS = 1;

    public enum Scope { IP, ACCOUNT }

    /**
     * @param allowed       intento admitido (y reservado)
     * @param auditable     true solo la primera vez que una clave bloqueada rechaza dentro de su ventana de bloqueo
     *                      (evita una fila de auditoria por cada 429); los rechazos por intentos en vuelo no se auditan
     */
    public record Decision(boolean allowed, Scope scope, long retryAfterSeconds, boolean auditable) {
        static final Decision ALLOWED = new Decision(true, null, 0, false);
    }

    private static final class Entry {
        int failures;
        int inFlight;
        Instant windowStart;
        Instant blockedUntil;
        Instant lastTouched;
        boolean blockAudited;

        boolean blocked(Instant now) {
            return blockedUntil != null && blockedUntil.isAfter(now);
        }

        boolean evictable(Instant now) {
            return inFlight == 0 && !blocked(now);
        }
    }

    private final Clock clock;
    private final Map<String, Entry> byIp = new HashMap<>();
    private final Map<String, Entry> byAccount = new HashMap<>();

    public LoginRateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** Evalua los limites y, si admite el intento, lo reserva (cuenta e IP) de forma atomica. */
    public synchronized Decision check(String ipKey, String accountKey) {
        Instant now = clock.instant();
        Entry account = refresh(byAccount.get(accountKey), now);
        Entry ip = refresh(byIp.get(ipKey), now);

        if (account != null && account.blocked(now)) {
            return denied(Scope.ACCOUNT, account, account.blockedUntil, now);
        }
        if (ip != null && ip.failures >= IP_MAX_FAILURES) {
            return denied(Scope.IP, ip, ip.windowStart.plus(WINDOW), now);
        }
        if (account != null && account.failures + account.inFlight >= ACCOUNT_MAX_FAILURES) {
            return new Decision(false, Scope.ACCOUNT, IN_FLIGHT_RETRY_SECONDS, false);
        }
        if (ip != null && ip.failures + ip.inFlight >= IP_MAX_FAILURES) {
            return new Decision(false, Scope.IP, IN_FLIGHT_RETRY_SECONDS, false);
        }
        reserve(byAccount, accountKey, account, now);
        reserve(byIp, ipKey, ip, now);
        return Decision.ALLOWED;
    }

    /** Convierte el intento reservado en un fallo. */
    public synchronized void recordFailure(String ipKey, String accountKey) {
        Instant now = clock.instant();

        Entry ip = refresh(byIp.get(ipKey), now);
        if (ip == null) {
            ip = newEntry(byIp, ipKey, now);
        }
        ip.inFlight = Math.max(0, ip.inFlight - 1);
        ip.failures++;
        ip.lastTouched = now;

        Entry account = refresh(byAccount.get(accountKey), now);
        if (account == null) {
            account = newEntry(byAccount, accountKey, now);
        }
        account.inFlight = Math.max(0, account.inFlight - 1);
        account.failures++;
        account.lastTouched = now;
        if (account.failures >= ACCOUNT_MAX_FAILURES && account.blockedUntil == null) {
            account.blockedUntil = now.plus(ACCOUNT_BLOCK);
            account.blockAudited = false;
        }
    }

    /** Convierte el intento reservado en un exito: resetea la cuenta y libera la reserva de IP. */
    public synchronized void recordSuccess(String ipKey, String accountKey) {
        Entry account = byAccount.get(accountKey);
        if (account != null) {
            account.inFlight = Math.max(0, account.inFlight - 1);
            account.failures = 0;
            account.blockedUntil = null;
            account.blockAudited = false;
            account.windowStart = clock.instant();
            dropIfIdle(byAccount, accountKey, account);
        }
        releaseIp(ipKey);
    }

    /** Libera una reserva que no termino ni en exito ni en fallo (saturacion, error interno). */
    public synchronized void release(String ipKey, String accountKey) {
        Entry account = byAccount.get(accountKey);
        if (account != null) {
            account.inFlight = Math.max(0, account.inFlight - 1);
            dropIfIdle(byAccount, accountKey, account);
        }
        releaseIp(ipKey);
    }

    synchronized int trackedIps() {
        return byIp.size();
    }

    synchronized int trackedAccounts() {
        return byAccount.size();
    }

    private void releaseIp(String ipKey) {
        Entry ip = byIp.get(ipKey);
        if (ip != null) {
            ip.inFlight = Math.max(0, ip.inFlight - 1);
            dropIfIdle(byIp, ipKey, ip);
        }
    }

    private static void dropIfIdle(Map<String, Entry> map, String key, Entry entry) {
        if (entry.failures == 0 && entry.inFlight == 0 && entry.blockedUntil == null) {
            map.remove(key);
        }
    }

    /** Reinicia ventanas/bloqueos vencidos conservando los intentos en vuelo. */
    private static Entry refresh(Entry entry, Instant now) {
        if (entry == null) {
            return null;
        }
        if (entry.blockedUntil != null) {
            if (!entry.blockedUntil.isAfter(now)) {
                entry.failures = 0;
                entry.blockedUntil = null;
                entry.blockAudited = false;
                entry.windowStart = now;
            }
        } else if (!entry.windowStart.plus(WINDOW).isAfter(now)) {
            entry.failures = 0;
            entry.windowStart = now;
        }
        return entry;
    }

    private void reserve(Map<String, Entry> map, String key, Entry existing, Instant now) {
        Entry entry = existing != null ? existing : newEntry(map, key, now);
        entry.inFlight++;
        entry.lastTouched = now;
    }

    private Decision denied(Scope scope, Entry entry, Instant until, Instant now) {
        long seconds = Math.max(1, Duration.between(now, until).plusMillis(999).toSeconds());
        boolean first = !entry.blockAudited;
        entry.blockAudited = true;
        return new Decision(false, scope, seconds, first);
    }

    private Entry newEntry(Map<String, Entry> map, String key, Instant now) {
        map.remove(key);
        if (map.size() >= MAX_ENTRIES) {
            evict(map, now);
        }
        Entry entry = new Entry();
        entry.windowStart = now;
        entry.lastTouched = now;
        map.put(key, entry);
        return entry;
    }

    /** Purga vencidos; si sigue lleno quita el menos reciente, prefiriendo entradas ociosas y no bloqueadas. */
    private void evict(Map<String, Entry> map, Instant now) {
        map.values().removeIf(e -> e.inFlight == 0 && (e.blockedUntil != null
                ? !e.blockedUntil.isAfter(now) : !e.windowStart.plus(WINDOW).isAfter(now)));
        if (map.size() < MAX_ENTRIES) {
            return;
        }
        String oldest = null;
        boolean oldestProtected = true;
        Instant oldestTouched = null;
        for (Map.Entry<String, Entry> candidate : map.entrySet()) {
            boolean isProtected = !candidate.getValue().evictable(now);
            Instant touched = candidate.getValue().lastTouched;
            boolean better = oldest == null
                    || (oldestProtected && !isProtected)
                    || (oldestProtected == isProtected && touched.isBefore(oldestTouched));
            if (better) {
                oldest = candidate.getKey();
                oldestProtected = isProtected;
                oldestTouched = touched;
            }
        }
        if (oldest != null) {
            map.remove(oldest);
        }
    }
}
