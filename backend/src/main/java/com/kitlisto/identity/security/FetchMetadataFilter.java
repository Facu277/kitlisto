package com.kitlisto.identity.security;

import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.ProblemResponses;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * Defensa adicional contra CSRF (resource isolation de Fetch Metadata): los navegadores informan
 * {@code Sec-Fetch-Site}; una solicitud que modifica estado marcada {@code cross-site} se rechaza antes de mirar
 * el token. Los clientes que no son navegadores no envian la cabecera y siguen sujetos al token CSRF.
 */
final class FetchMetadataFilter extends OncePerRequestFilter {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String site = request.getHeader("Sec-Fetch-Site");
        if (site != null && "cross-site".equalsIgnoreCase(site.strip()) && !SAFE_METHODS.contains(request.getMethod())) {
            ProblemResponses.write(response, HttpStatus.FORBIDDEN, ErrorCodes.CSRF_INVALID, "Acceso denegado",
                    "Solicitud entre sitios no permitida.");
            return;
        }
        chain.doFilter(request, response);
    }
}
