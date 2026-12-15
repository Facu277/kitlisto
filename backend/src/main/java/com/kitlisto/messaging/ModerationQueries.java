package com.kitlisto.messaging;

import com.kitlisto.shared.PageResult;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Denuncias para la moderacion del admin de plataforma (6b). Se une a la transaccion de quien llama, que debe estar en
 * modo admin de plataforma. La base impone los limites: solo ve conversaciones denunciadas, lee el texto solo con una
 * denuncia abierta y solo puede cerrar la conversacion. Nunca devuelve nombre, email ni telefono del comprador.
 */
public interface ModerationQueries {

    /**
     * Denuncia con metadatos de su conversacion. {@code kind}: ORDER o INQUIRY. {@code offerTitle}: solo consultas.
     * {@code openReportsOnConversation}: denuncias abiertas sobre la misma conversacion (de una o ambas partes).
     */
    record ReportRow(UUID id, UUID accountId, String accountName, UUID conversationId, String kind, String offerTitle,
                     String reporter, String reason, String status, Instant createdAt, Instant resolvedAt,
                     String resolutionNote, Instant conversationCreatedAt, Instant moderationClosedAt,
                     boolean messagesDeleted, int openReportsOnConversation) {
    }

    /** Mensaje para revisar: autor (BUYER o BOOKSTORE), texto y fecha; sin datos del autor. */
    record ReviewMessage(UUID id, String author, String body, Instant createdAt) {
    }

    PageResult<ReportRow> list(String status, int page, int size);

    Optional<ReportRow> find(UUID reportId);

    /** Mensajes de la conversacion; la base devuelve vacio si no hay una denuncia abierta. */
    List<ReviewMessage> messages(UUID conversationId);

    /**
     * Resuelve todas las denuncias abiertas de la conversacion (la decision es sobre la conversacion). Devuelve cuantas
     * resolvio: 0 si no quedaba ninguna abierta (sin carrera: lo decide la base).
     */
    int resolveConversation(UUID conversationId, String status, String note, UUID adminId, Instant now);

    /** Cierra la conversacion por moderacion (requiere una denuncia abierta). Devuelve si cambio. */
    boolean closeConversation(UUID conversationId, Instant now);
}
