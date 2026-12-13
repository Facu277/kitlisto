package com.kitlisto.providers;

/**
 * Genera un enlace de WhatsApp con texto precompletado. Nunca envía mensajes: la persona decide abrirlo.
 */
public interface WhatsAppLinkGenerator {

    /**
     * @param phoneDigits número internacional solo con dígitos (8 a 15), p. ej. {@code 5493880000000}
     * @param text        texto sugerido (máx. 1000 caracteres)
     */
    Link generate(String phoneDigits, String text);

    record Link(String url, String text) {
    }
}
