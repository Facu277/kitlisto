package com.kitlisto.messaging;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Modelos de mensajeria. Nunca se registran en logs ni auditoria el texto de los mensajes. */
public final class MessagingModels {

    private MessagingModels() {
    }

    public static final String BUYER = "BUYER";
    public static final String BOOKSTORE = "BOOKSTORE";
    public static final int MAX_BODY = 1000;

    public record Message(UUID id, long seq, String author, String body, Instant createdAt) {
    }

    /**
     * Conversacion de un pedido vista por una de las partes. {@code moderationClosed}: la cerro la administracion tras
     * una denuncia (nadie vuelve a escribir).
     */
    public record Thread(String orderCode, List<Message> messages, int unread, boolean writable,
                         Instant writableUntil, boolean moderationClosed) {
    }

    public record UnreadByOrder(UUID orderId, int unread) {
    }

    public static final String OPEN = "OPEN";
    public static final String CLOSED = "CLOSED";

    /** Consulta de un comprador invitado sobre una oferta (sin pedido). Nombre y email son null si se anonimizo. */
    public record Inquiry(UUID id, UUID tenantId, UUID offerId, String offerTitle, String sellerName, String status,
                          String buyerName, String buyerEmail, Instant createdAt, Instant lastActivityAt,
                          Instant closedAt, boolean anonymized, long buyerReadSeq, long bookstoreReadSeq,
                          UUID idempotencyKey, boolean moderationClosed) {

        public boolean open() {
            return OPEN.equals(status);
        }
    }

    public record InquiryView(Inquiry inquiry, List<Message> messages, int unread) {
    }

    public record InquirySummary(Inquiry inquiry, int unread) {
    }

    public record NewInquiry(UUID offerId, String buyerName, String buyerEmail, String body, UUID idempotencyKey) {

        @Override
        public String toString() {
            return "NewInquiry[***]";
        }
    }

    public record CreatedInquiry(InquiryView view, String accessToken, boolean replayed) {

        @Override
        public String toString() {
            return "CreatedInquiry[***]";
        }
    }

    record Due(UUID id, UUID tenantId) {
    }

    record Conversation(UUID id, UUID tenantId, UUID orderId, long buyerReadSeq, long bookstoreReadSeq,
                        Instant moderationClosedAt) {
    }

    /** Motivo de una denuncia: lista cerrada, sin texto libre (no suma datos personales). */
    public enum ReportReason { ACOSO, SPAM, FRAUDE, DATOS_DE_TERCEROS, CONTENIDO_INAPROPIADO, OTRO }

    /** Denuncia vista por la parte que la hizo. {@code replayed}: ya habia una abierta de esa parte. */
    public record Report(UUID id, String reason, String status, Instant createdAt, boolean replayed) {
    }
}
