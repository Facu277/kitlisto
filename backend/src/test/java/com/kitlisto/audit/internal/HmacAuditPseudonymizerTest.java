package com.kitlisto.audit.internal;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HmacAuditPseudonymizerTest {

    private static final String KEY = "clave-de-prueba-de-al-menos-32-caracteres";

    @Test
    void isDeterministicHexSha256AndDependsOnTheKey() {
        HmacAuditPseudonymizer a = new HmacAuditPseudonymizer(KEY);
        HmacAuditPseudonymizer b = new HmacAuditPseudonymizer(KEY + "-otra");
        String hmac = a.hmac("ana@example.test");

        assertThat(hmac).matches("[0-9a-f]{64}").doesNotContain("ana");
        assertThat(a.hmac("ana@example.test")).isEqualTo(hmac);
        assertThat(a.hmac("bea@example.test")).isNotEqualTo(hmac);
        assertThat(b.hmac("ana@example.test")).isNotEqualTo(hmac);
    }

    @Test
    void missingOrShortKeyAbortsStartupWithoutEchoingTheValue() {
        assertThatThrownBy(() -> new HmacAuditPseudonymizer("")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new HmacAuditPseudonymizer("corta-secreta"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("corta-secreta");
    }
}
