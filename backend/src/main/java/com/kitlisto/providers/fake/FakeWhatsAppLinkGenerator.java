package com.kitlisto.providers.fake;

import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.WhatsAppLinkGenerator;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Construye la URL {@code https://wa.me/...} con texto precompletado. No abre ni envía nada.
 */
public class FakeWhatsAppLinkGenerator implements WhatsAppLinkGenerator, FakeProvider {

    static final int MAX_TEXT_LENGTH = 1000;
    private static final Pattern PHONE_DIGITS = Pattern.compile("\\d{8,15}");

    @Override
    public Link generate(String phoneDigits, String text) {
        if (phoneDigits == null || !PHONE_DIGITS.matcher(phoneDigits).matches()) {
            throw new IllegalArgumentException("El teléfono debe tener entre 8 y 15 dígitos, sin símbolos");
        }
        if (text == null || text.isBlank() || text.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException("El texto es obligatorio y admite hasta " + MAX_TEXT_LENGTH + " caracteres");
        }
        String encoded = URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
        return new Link("https://wa.me/" + phoneDigits + "?text=" + encoded, text);
    }
}
