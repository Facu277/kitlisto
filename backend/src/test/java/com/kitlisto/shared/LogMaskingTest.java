package com.kitlisto.shared;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LogMaskingTest {

    @Test
    void masksLocalPartAndDomain() {
        assertThat(LogMasking.maskEmail("usuario@dominio.test")).isEqualTo("u***@d***.test");
        assertThat(LogMasking.maskEmail("a@b.c")).isEqualTo("a***@b***.c");
    }

    @Test
    void oddInputsAreFullyMasked() {
        assertThat(LogMasking.maskEmail(null)).isEqualTo("***");
        assertThat(LogMasking.maskEmail("sin-arroba")).isEqualTo("***");
        assertThat(LogMasking.maskEmail("@dominio.test")).isEqualTo("***");
        assertThat(LogMasking.maskEmail("usuario@")).isEqualTo("***");
    }

    @Test
    void neverReturnsTheFullEmail() {
        assertThat(LogMasking.maskEmail("persona.larga@ejemplo.example.test")).doesNotContain("persona").doesNotContain("ejemplo");
    }
}
