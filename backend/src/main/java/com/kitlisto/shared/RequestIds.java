package com.kitlisto.shared;

import org.slf4j.MDC;

/** Acceso al identificador de la solicitud en curso (lo fija {@code RequestIdFilter}; sirve para logs y auditoria). */
public final class RequestIds {

    public static final String MDC_KEY = "requestId";
    public static final String HEADER = "X-Request-Id";

    private RequestIds() {
    }

    /** Identificador de la solicitud actual o {@code null} fuera de una solicitud HTTP. */
    public static String current() {
        return MDC.get(MDC_KEY);
    }
}
