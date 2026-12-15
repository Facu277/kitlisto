package com.kitlisto.identity.account;

import com.kitlisto.testsupport.MutableClock;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** Limites por IP de los enlaces de activacion (6e): aceptar 10 y consultar 30 cada 10 minutos. */
class InvitationRateLimitFilterTest {

    private static final String CURRENT = "/api/v1/account/invitations/current";

    private final MutableClock clock = new MutableClock(Instant.parse("2027-02-01T10:00:00Z"));
    private final InvitationRateLimitFilter filter = new InvitationRateLimitFilter(clock);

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
    void acceptingAndViewingAreLimitedPerIpAndTheWindowResets() throws Exception {
        assertThat(allowedBefore429("POST", CURRENT + "/accept", "10.1.0.1", 20)).isEqualTo(10);
        MockHttpServletResponse blocked = call("POST", CURRENT + "/accept", "10.1.0.1");
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isNotBlank();
        assertThat(blocked.getContentAsString()).contains("ACCOUNT_RATE_LIMITED");

        assertThat(allowedBefore429("GET", CURRENT, "10.1.0.1", 40)).as("consultar tiene su propio cupo").isEqualTo(30);
        assertThat(call("POST", CURRENT + "/accept", "10.1.0.2").getStatus()).as("otra IP").isEqualTo(200);

        clock.advance(Duration.ofMinutes(10).plusSeconds(1));
        assertThat(call("POST", CURRENT + "/accept", "10.1.0.1").getStatus()).isEqualTo(200);
    }

    @Test
    void otherPathsAreNotFiltered() throws Exception {
        for (int i = 0; i < 50; i++) {
            assertThat(call("POST", "/api/v1/account/password", "10.1.1.1").getStatus()).isEqualTo(200);
        }
    }
}
