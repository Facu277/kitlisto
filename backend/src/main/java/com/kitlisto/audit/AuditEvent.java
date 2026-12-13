package com.kitlisto.audit;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Evento de auditoria. {@code tenantId == null} indica evento de plataforma (login fallido, etc.): debe escribirse
 * fuera de una transaccion fijada a un tenant. La metadata se sanea al construir: claves en snake_case sin palabras
 * sensibles ni nombres de datos personales, valores acotados.
 */
public record AuditEvent(String action, AuditOutcome outcome, ActorType actorType, UUID tenantId, UUID actorUserId,
                         String entityType, UUID entityId, Map<String, Object> metadata) {

    static final int MAX_VALUE_LENGTH = 500;
    private static final Pattern KEY = Pattern.compile("^[a-z][a-z0-9_]{0,63}$");
    private static final Pattern FORBIDDEN_KEY = Pattern.compile("password|passwd|secret|token|cookie|authorization|session|hash");
    /** Claves (o segmentos separados por guion bajo) que por nombre indican datos personales o contenido libre. */
    private static final Set<String> FORBIDDEN_SEGMENTS = Set.of("email", "phone", "telefono", "name", "nombre",
            "message", "mensaje", "body", "dni", "cuit", "address", "direccion");
    /** Excepcion explicita: huella HMAC del email (no es reversible sin la clave del servidor). */
    private static final Set<String> ALLOWED_KEYS = Set.of("email_hmac");

    public AuditEvent {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(actorType, "actorType");
        metadata = sanitize(metadata);
    }

    /** Evento con actor explicito. */
    public static AuditEvent of(String action, AuditOutcome outcome, ActorType actorType, UUID tenantId, UUID actorUserId,
                                String entityType, UUID entityId, Map<String, Object> metadata) {
        return new AuditEvent(action, outcome, actorType, tenantId, actorUserId, entityType, entityId, metadata);
    }

    /** Atajo: USER si hay actorUserId, GUEST si no. Para visitantes con usuario conocido usar el factory explicito. */
    public static AuditEvent of(String action, AuditOutcome outcome, UUID tenantId, UUID actorUserId,
                                String entityType, UUID entityId, Map<String, Object> metadata) {
        return new AuditEvent(action, outcome, actorUserId != null ? ActorType.USER : ActorType.GUEST, tenantId,
                actorUserId, entityType, entityId, metadata);
    }

    private static Map<String, Object> sanitize(Map<String, Object> raw) {
        Map<String, Object> clean = new LinkedHashMap<>();
        if (raw == null) {
            return clean;
        }
        raw.forEach((key, value) -> {
            if (key == null || !KEY.matcher(key).matches() || FORBIDDEN_KEY.matcher(key).find() || forbiddenSegment(key)) {
                throw new IllegalArgumentException("Clave de metadata de auditoria no permitida");
            }
            if (value == null) {
                return;
            }
            if (value instanceof Number || value instanceof Boolean) {
                clean.put(key, value);
            } else if (value instanceof List<?> list) {
                clean.put(key, list.stream().map(item -> truncate(String.valueOf(item))).toList());
            } else {
                clean.put(key, truncate(String.valueOf(value)));
            }
        });
        return clean;
    }

    private static boolean forbiddenSegment(String key) {
        if (ALLOWED_KEYS.contains(key)) {
            return false;
        }
        for (String segment : key.split("_")) {
            if (FORBIDDEN_SEGMENTS.contains(segment)) {
                return true;
            }
        }
        return false;
    }

    private static String truncate(String text) {
        return text.length() > MAX_VALUE_LENGTH ? text.substring(0, MAX_VALUE_LENGTH) : text;
    }
}
