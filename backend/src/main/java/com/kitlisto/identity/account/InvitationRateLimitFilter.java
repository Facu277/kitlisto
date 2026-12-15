package com.kitlisto.identity.account;

import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.FixedWindowLimiter;
import com.kitlisto.shared.ProblemResponses;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;

/**
 * Limites por IP de /api/v1/account/invitations/** (enlaces de activacion): activar 10 cada 10 minutos y consultar 30
 * cada 10 minutos. 429 Problem Details con Retry-After.
 */
@Component
class InvitationRateLimitFilter extends OncePerRequestFilter {

    private static final String PREFIX = "/api/v1/account/invitations";
    private static final Duration WINDOW = Duration.ofMinutes(10);

    private final FixedWindowLimiter limiter;

    InvitationRateLimitFilter(Clock clock) {
        this.limiter = new FixedWindowLimiter(clock, 10_000, WINDOW);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(PREFIX + "/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean accept = "POST".equals(request.getMethod());
        String ip = String.valueOf(request.getRemoteAddr());
        long retryAfter = limiter.acquire((accept ? "ACCEPT|" : "VIEW|") + ip, accept ? 10 : 30, WINDOW);
        if (retryAfter > 0) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
            ProblemResponses.write(response, HttpStatus.TOO_MANY_REQUESTS, ErrorCodes.ACCOUNT_RATE_LIMITED,
                    "Demasiadas solicitudes", "Demasiadas solicitudes. Probá de nuevo más tarde.");
            return;
        }
        chain.doFilter(request, response);
    }
}
