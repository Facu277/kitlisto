package com.kitlisto.orders.web;

import com.kitlisto.orders.web.OrderRateLimiter.Bucket;
import com.kitlisto.shared.ErrorCodes;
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

/** Aplica {@link OrderRateLimiter} a /api/v1/orders/** (429 Problem Details con Retry-After). */
@Component
class OrderRateLimitFilter extends OncePerRequestFilter {

    private static final String PREFIX = "/api/v1/orders";

    private final OrderRateLimiter limiter;

    OrderRateLimitFilter(OrderRateLimiter limiter) {
        this.limiter = limiter;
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
        Bucket bucket = !post ? Bucket.ACCESS
                : uri.equals(PREFIX) ? Bucket.CREATE
                : uri.equals(PREFIX + "/link-resend") ? Bucket.RESEND
                : uri.equals(PREFIX + "/current/messages") ? Bucket.MESSAGE
                : Bucket.ACCESS;
        long retryAfter = limiter.acquire(bucket, String.valueOf(request.getRemoteAddr()));
        if (retryAfter == 0) {
            chain.doFilter(request, response);
            return;
        }
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
        ProblemResponses.write(response, HttpStatus.TOO_MANY_REQUESTS, ErrorCodes.ORDER_RATE_LIMITED,
                "Demasiadas solicitudes", "Hiciste muchos pedidos o consultas seguidas. Esperá unos minutos y volvé a intentar.");
    }
}
