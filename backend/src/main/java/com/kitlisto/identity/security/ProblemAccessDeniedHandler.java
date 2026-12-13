package com.kitlisto.identity.security;

import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.ProblemResponses;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;

import java.io.IOException;

/** 403: CSRF invalido/ausente (CSRF_INVALID) o rol insuficiente (FORBIDDEN), como Problem Details sin mas detalle. */
final class ProblemAccessDeniedHandler implements AccessDeniedHandler {

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException {
        if (accessDeniedException instanceof CsrfException) {
            ProblemResponses.write(response, HttpStatus.FORBIDDEN, ErrorCodes.CSRF_INVALID, "Acceso denegado",
                    "Token CSRF ausente o inválido.");
            return;
        }
        ProblemResponses.write(response, HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "Acceso denegado",
                "No tiene permiso para esta operación.");
    }
}
