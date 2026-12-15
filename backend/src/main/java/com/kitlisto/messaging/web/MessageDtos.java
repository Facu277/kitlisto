package com.kitlisto.messaging.web;

import com.kitlisto.messaging.MessagingModels;
import com.kitlisto.messaging.MessagingModels.Message;
import com.kitlisto.messaging.MessagingModels.Thread;
import com.kitlisto.shared.SafeText;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Cuerpos y respuestas de mensajes. Solo texto; nunca el usuario de la libreria que escribio. */
public final class MessageDtos {

    private MessageDtos() {
    }

    public record PostMessageRequest(@NotBlank @Size(max = MessagingModels.MAX_BODY) @SafeText(allowLineBreaks = true)
                                     String body) {
        @Override
        public String toString() {
            return "PostMessageRequest[***]";
        }
    }

    public record MessageResponse(UUID id, String author, String body, Instant createdAt) {
        static MessageResponse from(Message m) {
            return new MessageResponse(m.id(), m.author(), m.body(), m.createdAt());
        }
    }

    /**
     * {@code writableUntil}: hasta cuando se puede escribir si el pedido ya cerro (null si sigue abierto).
     * {@code moderationClosed}: la cerro la administracion tras una denuncia.
     */
    public record ThreadResponse(String orderCode, List<MessageResponse> messages, int unread, boolean writable,
                                 Instant writableUntil, boolean moderationClosed) {
        static ThreadResponse from(Thread t) {
            return new ThreadResponse(t.orderCode(), t.messages().stream().map(MessageResponse::from).toList(),
                    t.unread(), t.writable(), t.writableUntil(), t.moderationClosed());
        }
    }

    /** Denuncia: solo un motivo de la lista, sin texto libre. */
    public record ReportRequest(@NotNull MessagingModels.ReportReason reason) {
    }

    /** {@code replayed}: ya habia una denuncia abierta de esta parte (se devuelve esa). */
    public record ReportResponse(UUID id, String reason, String status, Instant createdAt, boolean replayed) {
        static ReportResponse from(MessagingModels.Report r) {
            return new ReportResponse(r.id(), r.reason(), r.status(), r.createdAt(), r.replayed());
        }

        static org.springframework.http.ResponseEntity<ReportResponse> entity(MessagingModels.Report r) {
            return org.springframework.http.ResponseEntity.status(r.replayed() ? 200 : 201)
                    .header("Cache-Control", "no-store").body(from(r));
        }
    }

    public record UnreadResponse(int total, List<MessagingModels.UnreadByOrder> orders) {
    }
}
