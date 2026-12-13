package com.kitlisto.tenancy;

import java.util.Optional;

/**
 * Contexto de tenant del hilo actual. Lo fija el filtro de sesion tras revalidar la membresia y lo limpia al terminar
 * la solicitud (siempre en {@code finally}). Los hilos de pool nunca deben conservarlo.
 */
public final class TenantContextHolder {

    private static final ThreadLocal<TenantContext> CURRENT = new ThreadLocal<>();

    private TenantContextHolder() {
    }

    public static void set(TenantContext context) {
        CURRENT.set(context);
    }

    public static void clear() {
        CURRENT.remove();
    }

    public static Optional<TenantContext> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    /** @throws IllegalStateException si no hay contexto (falla antes de cualquier acceso a la base). */
    public static TenantContext require() {
        TenantContext context = CURRENT.get();
        if (context == null) {
            throw new IllegalStateException("No hay TenantContext: la operacion requiere una solicitud autenticada de una libreria");
        }
        return context;
    }
}
