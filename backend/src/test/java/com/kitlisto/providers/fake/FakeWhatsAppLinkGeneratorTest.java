package com.kitlisto.providers.fake;

import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.WhatsAppLinkGenerator.Link;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FakeWhatsAppLinkGeneratorTest {

    private static final String PHONE = "5493880000000";

    private final FakeWhatsAppLinkGenerator generator = new FakeWhatsAppLinkGenerator();

    @Test
    void isAFakeProvider() {
        assertThat(generator).isInstanceOf(FakeProvider.class);
    }

    @Test
    void buildsWaMeUrlWithEncodedText() {
        String text = "Hola, ¿tienen el kit 2+2 de Sala 4? Pedido #12 & más";

        Link link = generator.generate(PHONE, text);

        assertThat(link.text()).isEqualTo(text);
        assertThat(link.url()).startsWith("https://wa.me/" + PHONE + "?text=");
        String query = link.url().substring(link.url().indexOf("?text=") + "?text=".length());
        assertThat(query).doesNotContain(" ").doesNotContain("+").doesNotContain("&").doesNotContain("#")
                .contains("%20").contains("%2B").contains("%26").contains("%23");
        assertThat(URLDecoder.decode(query, StandardCharsets.UTF_8)).isEqualTo(text);
    }

    @Test
    void spacesAreEncodedAsPercent20() {
        assertThat(generator.generate(PHONE, "uno dos").url()).endsWith("?text=uno%20dos");
    }

    @ParameterizedTest
    @ValueSource(strings = {"12345678", "123456789012345"})
    void phoneBoundariesAreAccepted(String phone) {
        assertThat(generator.generate(phone, "hola").url()).startsWith("https://wa.me/" + phone + "?");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1234567", "1234567890123456", "+5493880000000", "549 388 0000000", "54938800000a0",
            "5493880000000/../x", ""})
    void invalidPhonesAreRejected(String phone) {
        assertThatThrownBy(() -> generator.generate(phone, "hola")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nullPhoneIsRejected() {
        assertThatThrownBy(() -> generator.generate(null, "hola")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void textLimitsAreEnforced() {
        assertThat(generator.generate(PHONE, "a".repeat(1000)).text()).hasSize(1000);

        assertThatThrownBy(() -> generator.generate(PHONE, "a".repeat(1001)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> generator.generate(PHONE, "   ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> generator.generate(PHONE, "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> generator.generate(PHONE, null)).isInstanceOf(IllegalArgumentException.class);
    }
}
