package com.kitlisto.providers;

import java.time.Instant;
import java.util.List;

/**
 * Buzón del email simulado (6e). Como no hay envío real, los enlaces de invitación y de pedidos/consultas solo
 * existen aquí: el admin de plataforma los ve para operar la demo. Solo existe con proveedores fake.
 * Nunca contiene el cuerpo de mensajes de usuarios (el texto sale de {@link EmailSender.Template}).
 */
public interface SimulatedMailbox {

    /** Máximo de entradas devueltas por {@link #recent(int)}. */
    int MAX_RECENT = 100;

    record Entry(String recipient, EmailSender.Template template, String actionUrl, Instant sentAt) {
    }

    /** Los emails más recientes primero, hasta {@code limit} (acotado a {@link #MAX_RECENT}). */
    List<Entry> recent(int limit);
}
