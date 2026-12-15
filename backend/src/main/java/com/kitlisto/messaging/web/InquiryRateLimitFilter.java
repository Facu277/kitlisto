package com.kitlisto.messaging.web;

import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.FixedWindowLimiter;
import com.kitlisto.shared.ProblemResponses;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;

/**
 * Limites por IP de /api/v1/conversations/** (consultas de invitados): crear 5 por hora (configurable), escribir 20
 * cada 10 minutos, reenviar enlaces 5 cada 10 minutos y el resto 60 por minuto. 429 Problem Details con Retry-After.
 */
@Component
class InquiryRateLimitFilter extends OncePerRequestFilter {

    private static final String PREFIX = "/api/v1/conversations";
    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration TEN_MINUTES = Duration.ofMinutes(10);

    private final FixedWindowLimiter limiter;
    private final int createLimit;

    InquiryRateLimitFilter(Clock clock, @Value("${kitlisto.messaging.inquiry-create-limit:5}") int createLimit) {
        this.limiter = new FixedWindowLimiter(clock, 10_000, HOUR);
        this.createLimit = createLimit;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return !(uri.equals(PREFIX) || uri.startsWith(PREFIX + "/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String uri = request.getRequestURI();
        boolean post = "POST".equals(request.getMethod());
        String ip = String.valueOf(request.getRemoteAddr());
        long retryAfter;
        if (post && uri.equals(PREFIX)) {
            retryAfter = limiter.acquire("CREATE|" + ip, createLimit, HOUR);
        } else if (post && uri.equals(PREFIX + "/current/messages")) {
            retryAfter = limiter.acquire("MESSAGE|" + ip, 20, TEN_MINUTES);
        } else if (post && uri.equals(PREFIX + "/link-resend")) {
            retryAfter = limiter.acquire("RESEND|" + ip, 5, TEN_MINUTES);
        } else {
            retryAfter = limiter.acquire("ACCESS|" + ip, 60, Duration.ofMinutes(1));
        }
        if (retryAfter == 0) {
            chain.doFilter(request, response);
            return;
        }
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
        ProblemResponses.write(response, HttpStatus.TOO_MANY_REQUESTS, ErrorCodes.INQUIRY_RATE_LIMITED,
                "Demasiadas solicitudes", "Hiciste muchas consultas seguidas. Esperá un rato y volvé a intentar.");
    }
}
