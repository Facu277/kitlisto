package com.kitlisto.identity.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClientInfoTest {

    @Test
    void truncatesIpv4To24AndIpv6To48() {
        assertThat(ClientInfo.truncate("203.0.113.57")).isEqualTo("203.0.113.0/24");
        assertThat(ClientInfo.truncate("2001:db8:abcd:1234:5678:9abc:def0:1234")).isEqualTo("2001:db8:abcd::/48");
    }

    @Test
    void nonLiteralInputNeverTriggersNameResolution() {
        assertThat(ClientInfo.truncate("no-es-una-ip.example.invalid")).isEqualTo("unknown");
        assertThat(ClientInfo.rateLimitKey("no-es-una-ip.example.invalid")).isEqualTo("unknown");
    }

    @Test
    void ipv6RateLimitKeyUsesThe64BitPrefix() {
        assertThat(ClientInfo.rateLimitKey("2001:db8:abcd:1234:5678:9abc:def0:1234"))
                .isEqualTo(ClientInfo.rateLimitKey("2001:db8:abcd:1234:ffff:ffff:ffff:ffff"));
        assertThat(ClientInfo.rateLimitKey("2001:db8:abcd:1234::1"))
                .isNotEqualTo(ClientInfo.rateLimitKey("2001:db8:abcd:1235::1"));
    }

    @Test
    void userAgentIsStrippedOfControlCharactersAndLimitedTo200() {
        assertThat(ClientInfo.cleanUserAgent("Agent\r\nInjected")).isEqualTo("AgentInjected");
        assertThat(ClientInfo.cleanUserAgent("a".repeat(500))).hasSize(200);
        assertThat(ClientInfo.cleanUserAgent(null)).isEmpty();
    }
}
