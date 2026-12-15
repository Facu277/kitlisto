package com.kitlisto.messaging.web;

import com.kitlisto.testsupport.MutableClock;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** Limites por IP de las consultas de invitados (6e): crear, escribir, reenviar y acceso, con 429 y Retry-After. */
class InquiryRateLimitFilterTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2027-02-01T10:00:00Z"));
    private final InquiryRateLimitFilter filter = new InquiryRateLimitFilter(clock, 5);

    private MockHttpServletResponse call(String method, String uri, String ip) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRequestURI(uri);
        request.setRemoteAddr(ip);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    private int allowedBefore429(String method, String uri, String ip, int max) throws Exception {
        for (int i = 0; i < max; i++) {
            if (call(method, uri, ip).getStatus() == 429) {
                return i;
            }
        }
        return max;
    }

    @Test
    void creatingIsLimitedPerIpPerHourWithRetryAfterAndProblemDetails() throws Exception {
        assertThat(allowedBefore429("POST", "/api/v1/conversations", "10.0.0.1", 10)).isEqualTo(5);
        MockHttpServletResponse blocked = call("POST", "/api/v1/conversations", "10.0.0.1");
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isNotBlank();
        assertThat(blocked.getContentAsString()).contains("INQUIRY_RATE_LIMITED");
        assertThat(call("POST", "/api/v1/conversations", "10.0.0.2").getStatus()).as("otra IP").isEqualTo(200);

        clock.advance(Duration.ofHours(1).plusSeconds(1));
        assertThat(call("POST", "/api/v1/conversations", "10.0.0.1").getStatus()).as("nueva ventana").isEqualTo(200);
    }

    @Test
    void messagesResendAndAccessHaveTheirOwnLimits() throws Exception {
        assertThat(allowedBefore429("POST", "/api/v1/conversations/current/messages", "10.0.1.1", 30)).isEqualTo(20);
        assertThat(allowedBefore429("POST", "/api/v1/conversations/link-resend", "10.0.1.1", 10)).isEqualTo(5);
        assertThat(allowedBefore429("GET", "/api/v1/conversations/current", "10.0.1.1", 80)).isEqualTo(60);
    }

    @Test
    void otherPathsAreNotFiltered() throws Exception {
        for (int i = 0; i < 100; i++) {
            assertThat(call("POST", "/api/v1/orders", "10.0.2.1").getStatus()).isEqualTo(200);
        }
    }
}
