package com.kitlisto.identity.mfa;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TotpTest {

    /** Secreto de los vectores de prueba de RFC 6238 (SHA-1). */
    private static final byte[] RFC_SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    @Test
    void matchesTheRfc6238TestVectorsTruncatedToSixDigits() {
        assertThat(Totp.codeAt(RFC_SECRET, Totp.stepAt(59))).isEqualTo("287082");
        assertThat(Totp.codeAt(RFC_SECRET, Totp.stepAt(1111111109))).isEqualTo("081804");
        assertThat(Totp.codeAt(RFC_SECRET, Totp.stepAt(1234567890))).isEqualTo("005924");
        assertThat(Totp.codeAt(RFC_SECRET, Totp.stepAt(2000000000))).isEqualTo("279037");
    }

    @Test
    void acceptsOneStepOfClockDriftAndRejectsTheRest() {
        long now = 1_700_000_000L;
        long step = Totp.stepAt(now);
        assertThat(Totp.match(RFC_SECRET, Totp.codeAt(RFC_SECRET, step), now)).hasValue(step);
        assertThat(Totp.match(RFC_SECRET, Totp.codeAt(RFC_SECRET, step - 1), now)).hasValue(step - 1);
        assertThat(Totp.match(RFC_SECRET, Totp.codeAt(RFC_SECRET, step + 1), now)).hasValue(step + 1);
        assertThat(Totp.match(RFC_SECRET, Totp.codeAt(RFC_SECRET, step - 2), now)).isEmpty();
        assertThat(Totp.match(RFC_SECRET, Totp.codeAt(RFC_SECRET, step + 2), now)).isEmpty();
        assertThat(Totp.match(RFC_SECRET, null, now)).isEmpty();
        assertThat(Totp.match(RFC_SECRET, "12345", now)).isEmpty();
        assertThat(Totp.match(RFC_SECRET, "abcdef", now)).isEmpty();
    }

    @Test
    void encodesBase32WithoutPaddingAsAuthenticatorAppsExpect() {
        assertThat(Totp.base32("foobar".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MZXW6YTBOI");
        assertThat(Totp.base32(RFC_SECRET)).isEqualTo("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
        assertThat(Totp.base32(Totp.newSecret())).hasSize(32).matches("[A-Z2-7]+");
    }

    @Test
    void cipherRoundTripsUsesARandomIvAndRejectsTamperingOrAnotherKey() {
        MfaCipher cipher = new MfaCipher("clave-de-prueba-mfa-0123456789abcdef");
        byte[] secret = Totp.newSecret();
        String sealed = cipher.encrypt(secret);
        assertThat(cipher.decrypt(sealed)).isEqualTo(secret);
        assertThat(cipher.encrypt(secret)).isNotEqualTo(sealed);
        assertThat(sealed).doesNotContain(Totp.base32(secret));

        char[] chars = sealed.toCharArray();
        chars[20] = chars[20] == 'A' ? 'B' : 'A';
        assertThatThrownBy(() -> cipher.decrypt(new String(chars))).isInstanceOf(IllegalStateException.class);
        MfaCipher other = new MfaCipher("otra-clave-de-prueba-mfa-0123456789abc");
        assertThatThrownBy(() -> other.decrypt(sealed)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void cipherRefusesAShortOrMissingKeyWithoutEchoingIt() {
        assertThatThrownBy(() -> new MfaCipher("corta")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("KITLISTO_MFA_KEY").hasMessageNotContaining("corta");
        assertThatThrownBy(() -> new MfaCipher(null)).isInstanceOf(IllegalStateException.class);
    }
}
