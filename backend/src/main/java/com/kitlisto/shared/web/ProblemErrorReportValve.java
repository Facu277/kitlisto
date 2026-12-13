package com.kitlisto.shared.web;

import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.ProblemResponses;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ErrorReportValve;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Valvula de errores del contenedor. Los rechazos que Tomcat resuelve antes de llegar a Spring (rutas con %00, %ff,
 * %2f, etc.) devuelven Problem Details en lugar de la pagina HTML por defecto, sin version ni traza.
 */
public class ProblemErrorReportValve extends ErrorReportValve {

    @Override
    protected void report(Request request, Response response, Throwable throwable) {
        int status = response.getStatus();
        if (status < 400 || response.getContentWritten() > 0 || !response.setErrorReported()) {
            return;
        }
        boolean server = status >= 500;
        String body = ProblemResponses.json(status, ErrorCodes.forStatus(status),
                server ? "Error interno" : "Solicitud inválida",
                server ? "Ocurrió un error inesperado." : "No se pudo procesar la solicitud.", null);
        try {
            response.setContentType(ProblemResponses.MEDIA_TYPE);
            response.setCharacterEncoding(StandardCharsets.UTF_8);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            response.setContentLength(bytes.length);
            response.getOutputStream().write(bytes);
            response.flushBuffer();
        } catch (IOException | IllegalStateException ignored) {
            // la respuesta ya no es escribible: nada mas que hacer
        }
    }
}
