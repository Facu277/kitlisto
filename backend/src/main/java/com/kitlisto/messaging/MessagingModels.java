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

    /** Conversacion de un pedido vista por una de las partes. */
    public record Thread(String orderCode, List<Message> messages, int unread, boolean writable,
                         Instant writableUntil) {
    }

    public record UnreadByOrder(UUID orderId, int unread) {
    }

    record Conversation(UUID id, UUID tenantId, UUID orderId, long buyerReadSeq, long bookstoreReadSeq) {
    }
}
