package com.kitlisto.identity.security;

import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.ProblemResponses;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;

/** 401 como Problem Details, sin WWW-Authenticate ni detalle del motivo. */
final class ProblemAuthenticationEntryPoint implements AuthenticationEntryPoint {

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        ProblemResponses.write(response, HttpStatus.UNAUTHORIZED, ErrorCodes.UNAUTHENTICATED, "No autenticado",
                "Se requiere autenticación.");
    }
}
