package com.kitlisto.shared.web;

import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.ProblemResponses;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reemplaza al BasicErrorController de Spring Boot: cualquier error no controlado (500, excepciones del contenedor)
 * se responde como Problem Details generico, sin detalle interno. La cadena de seguridad solo permite el despacho
 * ERROR hacia aqui; una llamada directa a {@code /error} cae en deny-by-default.
 */
@RestController
public class ProblemErrorController implements ErrorController {

    @RequestMapping("/error")
    @PreAuthorize("permitAll()")
    public ResponseEntity<ProblemDetail> error(HttpServletRequest request) {
        Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        HttpStatus status = code instanceof Integer value && HttpStatus.resolve(value) != null
                ? HttpStatus.valueOf(value) : HttpStatus.INTERNAL_SERVER_ERROR;
        String title = status.is5xxServerError() ? "Error interno" : "Solicitud no válida";
        String detail = status.is5xxServerError() ? "Ocurrió un error inesperado." : "No se pudo procesar la solicitud.";
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(ProblemResponses.problem(status, ErrorCodes.forStatus(status.value()), title, detail));
    }
}
