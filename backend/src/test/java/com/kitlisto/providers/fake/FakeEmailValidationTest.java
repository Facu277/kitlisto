package com.kitlisto.providers.fake;

import com.kitlisto.providers.EmailSender.Notification;
import com.kitlisto.providers.EmailSender.Template;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Caso 13: por actionUrl o recipient no puede colarse texto libre ni caracteres de control (inyeccion de cabeceras).
 */
class FakeEmailValidationTest {

    private static final String RECIPIENT = "familia.demo@example.test";

    private static Notification withUrl(String url) {
        return new Notification(RECIPIENT, Template.NEW_MESSAGE_ACTIVITY, url);
    }

    private static Notification withRecipient(String recipient) {
        return new Notification(recipient, Template.NEW_MESSAGE_ACTIVITY, "/conversaciones/1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/conversaciones/123", "/pedidos/ab_CD-09", "/a/b/c/d", "/x"})
    void simpleInternalPathsAreAccepted(String url) {
        assertThat(withUrl(url).actionUrl()).isEqualTo(url);
    }

    @Test
    void actionUrlAcceptsUpTo200CharactersIncludingTheLeadingSlash() {
        assertThat(withUrl("/" + "a".repeat(199)).actionUrl()).hasSize(200);

        assertThatThrownBy(() -> withUrl("/" + "a".repeat(200))).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/conversaciones?texto=hola", "/conversaciones#fragmento", "/c\\onversaciones", "/http:/x",
            "/a:b", "/a b", "/a.b", "/a%20b", "/a%0d%0a", "/ñandú", "/a+b", "/a=b", "/a;b", "/a,b", "/a'b", "/a\"b",
            "//dominio", "//", "conversaciones/1", "", "http://externo/x", "javascript:alert(1)"})
    void actionUrlWithQueryFragmentBackslashColonOrOtherCharactersIsRejected(String url) {
        assertThatThrownBy(() -> withUrl(url)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/a\nb", "/a\rb", "/a\r\nSubject: x", "/a\u0000b", "/a\tb", "/a\u007fb", "/a‮b",
            "/conversaciones/1\n", "/conversaciones/1\r\n"})
    void actionUrlWithControlCharactersIsRejectedEvenAtTheEnd(String url) {
        assertThatThrownBy(() -> withUrl(url)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void actionUrlMessageDoesNotEchoTheInput() {
        assertThatThrownBy(() -> withUrl("/texto-libre-secreto?x=1"))
                .hasMessageNotContaining("texto-libre-secreto");
    }

    @ParameterizedTest
    @ValueSource(strings = {"demo@example.test", "familia.demo@example.test", "a_b+tag@sub.example.test",
            "x@a-b.example.test", "A1@EXAMPLE.TEST"})
    void ordinaryAddressesAreAccepted(String recipient) {
        assertThat(withRecipient(recipient).recipient()).isEqualTo(recipient);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "sin-arroba", "", " ", "a@b", "a@@example.test", "@example.test", "a@", "a b@example.test",
            "a@exa mple.test", ".a@example.test", "a.@example.test", "a..b@example.test", "a@-example.test",
            "a@example-.test", "a@example..test", "a@example.test.", "<a@example.test>", "\"a\"@example.test",
            "a@example.test,b@example.test", "a@example.test;b@example.test", "ñ@example.test", "a@ejemplo.tést",
            "a@[127.0.0.1]", "a(comentario)@example.test"})
    void malformedAddressesAreRejected(String recipient) {
        assertThatThrownBy(() -> withRecipient(recipient)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a@example.test\n", "a@example.test\r\nBcc: x@example.test", "a\n@example.test",
            "a@example.test\u0000", "a\t@example.test", "a@example.test\u007f", "a@exam‮ple.test"})
    void recipientsWithControlCharactersAreRejected(String recipient) {
        assertThatThrownBy(() -> withRecipient(recipient)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void recipientLengthIsCappedAt254() {
        String domain = "d".repeat(60) + "." + "d".repeat(60) + ".test";                  // 126
        String local = "a".repeat(60) + "." + "b".repeat(60) + "." + "c".repeat(5);        // 127
        String exactly254 = local + "@" + domain;
        assertThat(exactly254).hasSize(254);

        assertThat(withRecipient(exactly254).recipient()).hasSize(254);

        String of255 = "z" + exactly254;
        assertThat(of255).hasSize(255);
        assertThatThrownBy(() -> withRecipient(of255)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void localPartSegmentsAreCappedAt64() {
        assertThat(withRecipient("a".repeat(64) + "@example.test").recipient()).isNotBlank();

        assertThatThrownBy(() -> withRecipient("a".repeat(65) + "@example.test"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void recipientMessageDoesNotEchoTheInput() {
        assertThatThrownBy(() -> withRecipient("secreto-42 con espacios@example.test"))
                .hasMessageNotContaining("secreto-42");
    }
}
