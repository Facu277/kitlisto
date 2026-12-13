package com.kitlisto.shared;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/**
 * Respuestas de error uniformes (RFC 9457, application/problem+json) sin stacktrace, mensaje de excepcion ni SQL.
 * Los textos son constantes en espanol; nunca se interpolan valores del cliente. Cada error lleva un {@code code}
 * estable (ver {@link ErrorCodes}) y {@code instance} = {@code urn:uuid:<requestId>} (no se repite la ruta pedida).
 */
public final class ProblemResponses {

    public static final String MEDIA_TYPE = "application/problem+json";

    private ProblemResponses() {
    }

    /** Para handlers MVC. */
    public static ProblemDetail problem(HttpStatus status, String code, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setProperty("code", code);
        String requestId = RequestIds.current();
        if (requestId != null) {
            problem.setProperty("requestId", requestId);
            problem.setInstance(URI.create("urn:uuid:" + requestId));
        }
        return problem;
    }

    /** Para filtros (EntryPoint, AccessDeniedHandler...) donde no hay MVC: escribe el JSON a mano. */
    public static void write(HttpServletResponse response, HttpStatus status, String code, String title, String detail)
            throws IOException {
        if (response.isCommitted()) {
            return;
        }
        response.setStatus(status.value());
        response.setContentType(MEDIA_TYPE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(json(status.value(), code, title, detail, RequestIds.current()));
    }

    /** JSON de un problema (reutilizado por la valvula de errores del contenedor). */
    public static String json(int status, String code, String title, String detail, String requestId) {
        StringBuilder json = new StringBuilder(200)
                .append("{\"type\":\"about:blank\",\"title\":\"").append(escape(title))
                .append("\",\"status\":").append(status)
                .append(",\"detail\":\"").append(escape(detail))
                .append("\",\"code\":\"").append(escape(code)).append('"');
        if (requestId != null) {
            json.append(",\"requestId\":\"").append(escape(requestId)).append("\",\"instance\":\"urn:uuid:")
                    .append(escape(requestId)).append('"');
        }
        return json.append('}').toString();
    }

    private static String escape(String text) {
        StringBuilder out = new StringBuilder(text.length() + 8);
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }
}
