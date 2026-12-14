package com.kitlisto.marketplace.web;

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

/** Aplica {@link MarketplaceRateLimiter} a /api/v1/marketplace/** (429 Problem Details con Retry-After). */
@Component
class MarketplaceRateLimitFilter extends OncePerRequestFilter {

    private static final String PREFIX = "/api/v1/marketplace/";

    private final MarketplaceRateLimiter limiter;

    MarketplaceRateLimitFilter(MarketplaceRateLimiter limiter) {
        this.limiter = limiter;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long retryAfter = limiter.acquire(String.valueOf(request.getRemoteAddr()));
        if (retryAfter == 0) {
            chain.doFilter(request, response);
            return;
        }
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
        ProblemResponses.write(response, HttpStatus.TOO_MANY_REQUESTS, ErrorCodes.MARKETPLACE_RATE_LIMITED,
                "Demasiadas solicitudes", "Hiciste muchas consultas seguidas. Esperá unos segundos y volvé a intentar.");
    }
}
