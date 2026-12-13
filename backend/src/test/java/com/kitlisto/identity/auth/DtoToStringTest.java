package com.kitlisto.identity.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DtoToStringTest {

    @Test
    void loginRequestToStringDoesNotExposePasswordOrEmail() {
        String text = new LoginRequest("ana@example.test", "Secreta-Super-123").toString();
        assertThat(text).doesNotContain("Secreta-Super-123").doesNotContain("ana@example.test");
    }

    @Test
    void csrfResponseToStringDoesNotExposeToken() {
        assertThat(new CsrfResponse("X-XSRF-TOKEN", "token-secreto").toString()).doesNotContain("token-secreto");
    }
}
