package com.kitlisto.providers.fake;

import com.kitlisto.providers.WhatsAppLinkGenerator;
import com.kitlisto.providers.WhatsAppLinkGenerator.Link;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Caso 14 de docs/product/11_pruebas_aceptacion.md: WhatsApp solo genera enlace.
 * Verifica que el puerto no tiene ninguna operacion de envio, que el generador no tiene estado ni conexion,
 * y que, con cualquier texto (incluidos intentos de inyeccion), la URL resultante sigue siendo
 * https://wa.me/{telefono}?text=... sin alterar host, ruta ni parametros.
 */
class FakeWhatsAppOnlyLinkTest {

    private static final String PHONE = "5493880000000";

    private final FakeWhatsAppLinkGenerator generator = new FakeWhatsAppLinkGenerator();

    @Test
    void thePortOnlyHasGenerateAndReturnsALinkValue() {
        List<Method> methods = Arrays.stream(WhatsAppLinkGenerator.class.getMethods())
                .filter(m -> !Modifier.isStatic(m.getModifiers())).toList();

        assertThat(methods).hasSize(1);
        assertThat(methods.getFirst().getName()).isEqualTo("generate");
        assertThat(methods.getFirst().getReturnType()).isEqualTo(Link.class);
    }

    @Test
    void linkValueHoldsOnlyUrlAndText() {
        Set<String> components = Arrays.stream(Link.class.getRecordComponents())
                .map(RecordComponent::getName).collect(Collectors.toSet());

        assertThat(components).containsExactlyInAnyOrder("url", "text");
    }

    @Test
    void generatorIsStatelessAndHoldsNoConnectionOrClient() {
        List<Field> instanceFields = Arrays.stream(FakeWhatsAppLinkGenerator.class.getDeclaredFields())
                .filter(f -> !Modifier.isStatic(f.getModifiers())).toList();

        assertThat(instanceFields).isEmpty();
    }

    @Test
    void fakeGeneratorExposesNoPublicMethodOtherThanGenerate() {
        List<String> names = Arrays.stream(FakeWhatsAppLinkGenerator.class.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers())).map(Method::getName).toList();

        assertThat(names).containsExactly("generate");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "&phone=1111111111",
            "#fragmento",
            "?text=otro&text=otro2",
            "https://evil.example.test/phishing",
            "@evil.example.test",
            "../../etc/passwd",
            "linea1\r\nLocation: https://evil.example.test",
            "%00%0d%0a",
            "emoji 😀 y acentos áéíóú ñ",
            "a b+c%d=e/f;g"
    })
    void adversarialTextNeverChangesHostPathOrParameters(String text) {
        Link link = generator.generate(PHONE, text);

        URI uri = URI.create(link.url());
        assertThat(uri.getScheme()).isEqualTo("https");
        assertThat(uri.getHost()).isEqualTo("wa.me");
        assertThat(uri.getUserInfo()).isNull();
        assertThat(uri.getPort()).isEqualTo(-1);
        assertThat(uri.getRawPath()).isEqualTo("/" + PHONE);
        assertThat(uri.getRawFragment()).isNull();
        assertThat(uri.getRawQuery()).startsWith("text=");
        assertThat(uri.getRawQuery().substring("text=".length()))
                .matches("[A-Za-z0-9._*%-]*")
                .doesNotContain("&").doesNotContain("=").doesNotContain("#").doesNotContain("?");
        assertThat(URLDecoder.decode(uri.getRawQuery().substring("text=".length()), StandardCharsets.UTF_8))
                .isEqualTo(text);
        assertThat(link.url()).doesNotContain("\r").doesNotContain("\n").doesNotContain(" ");
        assertThat(link.text()).isEqualTo(text);
    }

    @Test
    void generatingTheSameLinkTwiceIsDeterministic() {
        assertThat(generator.generate(PHONE, "Hola")).isEqualTo(generator.generate(PHONE, "Hola"));
    }

    @Test
    void urlOfAMaxLengthTextOfMultibyteCharactersIsStillWellFormed() {
        String text = "ñ".repeat(FakeWhatsAppLinkGenerator.MAX_TEXT_LENGTH);

        Link link = generator.generate(PHONE, text);

        assertThat(URI.create(link.url()).getHost()).isEqualTo("wa.me");
        assertThat(link.text()).hasSize(FakeWhatsAppLinkGenerator.MAX_TEXT_LENGTH);
    }
}
