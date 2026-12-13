package com.kitlisto.shared;

/** Enmascarado de datos personales para logs. Nunca se registra un email completo. */
public final class LogMasking {

    private LogMasking() {
    }

    /** {@code usuario@dominio.test} pasa a {@code u***@d***.test}; entradas raras devuelven {@code ***}. */
    public static String maskEmail(String email) {
        if (email == null) {
            return "***";
        }
        String value = email.strip();
        int at = value.indexOf('@');
        if (at < 1 || at == value.length() - 1) {
            return "***";
        }
        String local = value.substring(0, at);
        String domain = value.substring(at + 1);
        int lastDot = domain.lastIndexOf('.');
        String domainHead = domain.substring(0, 1) + "***";
        String domainTail = lastDot > 0 && lastDot < domain.length() - 1 ? domain.substring(lastDot) : "";
        return local.charAt(0) + "***@" + domainHead + domainTail;
    }
}
