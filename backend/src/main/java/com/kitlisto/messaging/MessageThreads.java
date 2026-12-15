package com.kitlisto.messaging;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.messaging.MessagingModels.Conversation;
import com.kitlisto.messaging.MessagingModels.Message;
import com.kitlisto.messaging.MessagingModels.Thread;
import com.kitlisto.orders.OrderAccess.OrderRef;
import com.kitlisto.providers.EmailSender;
import com.kitlisto.shared.AfterCommit;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.InvalidRequestException;
import com.kitlisto.tenancy.MembershipDirectory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Reglas de la conversacion de un pedido, comunes a comprador y libreria. Se une a la transaccion de quien llama, ya
 * fijada al tenant del pedido. Avisa a la otra parte por email simulado (sin el texto, como mucho uno cada 15 minutos
 * por conversacion y destinatario) despues de confirmar la transaccion.
 */
@Component
class MessageThreads {

    private static final Logger log = LoggerFactory.getLogger(MessageThreads.class);
    /** Se puede escribir hasta 30 dias despues de cerrado el pedido (decision de producto). */
    static final Duration WRITE_WINDOW = Duration.ofDays(30);
    static final Duration NOTIFY_WINDOW = Duration.ofMinutes(15);

    private final MessageRepository repository;
    private final MembershipDirectory memberships;
    private final EmailSender email;
    private final AuditLog audit;
    private final Clock clock;
    private final ConversationReports reports;

    MessageThreads(MessageRepository repository, MembershipDirectory memberships, EmailSender email, AuditLog audit,
                   Clock clock, ConversationReports reports) {
        this.reports = reports;
        this.repository = repository;
        this.memberships = memberships;
        this.email = email;
        this.audit = audit;
        this.clock = clock;
    }

    Thread view(OrderRef order, String side) {
        Optional<Conversation> conversation = repository.find(order.tenantId(), order.orderId());
        List<Message> messages = conversation.map(c -> repository.messages(order.tenantId(), c.id())).orElse(List.of());
        long readSeq = conversation.map(c -> MessagingModels.BUYER.equals(side) ? c.buyerReadSeq() : c.bookstoreReadSeq())
                .orElse(0L);
        int unread = (int) messages.stream().filter(m -> !m.author().equals(side) && m.seq() > readSeq).count();
        boolean moderated = conversation.map(c -> c.moderationClosedAt() != null).orElse(false);
        return new Thread(order.code(), messages, unread, writable(order) && !moderated, writableUntil(order),
                moderated);
    }

    Message post(OrderRef order, String side, UUID userId, String rawBody) {
        String body = normalize(rawBody);
        if (!writable(order)) {
            throw new ConflictException(ErrorCodes.CONVERSATION_CLOSED,
                    "La conversación de este pedido está cerrada: pasaron más de 30 días desde que se cerró.");
        }
        Instant now = clock.instant();
        Conversation conversation = repository.getOrCreate(order.tenantId(), order.orderId(), order.offerId());
        if (conversation.moderationClosedAt() != null) {
            throw moderationClosed();
        }
        Message message = repository.insert(order.tenantId(), conversation.id(), side, userId, body, now);
        repository.markRead(order.tenantId(), conversation.id(), side);
        boolean buyer = MessagingModels.BUYER.equals(side);
        audit.record(AuditEvent.of("MESSAGE_POSTED", AuditOutcome.SUCCESS, buyer ? ActorType.GUEST : ActorType.USER,
                order.tenantId(), userId, "customer_order", order.orderId(), Map.of("author", side)));
        notifyOtherSide(order, conversation, buyer, now);
        return message;
    }

    /** Denuncia la conversacion del pedido. 409 si todavia no hay mensajes (no hay nada que revisar). */
    MessagingModels.Report report(OrderRef order, String side, UUID userId, MessagingModels.ReportReason reason) {
        Conversation conversation = repository.find(order.tenantId(), order.orderId())
                .filter(c -> !repository.messages(order.tenantId(), c.id()).isEmpty())
                .orElseThrow(() -> new ConflictException(ErrorCodes.CONVERSATION_EMPTY,
                        "Todavía no hay mensajes en esta conversación."));
        return reports.report(order.tenantId(), conversation.id(), side, userId, reason);
    }

    void read(OrderRef order, String side) {
        repository.find(order.tenantId(), order.orderId())
                .ifPresent(c -> repository.markRead(order.tenantId(), c.id(), side));
    }

    private void notifyOtherSide(OrderRef order, Conversation conversation, boolean fromBuyer, Instant now) {
        String otherSide = fromBuyer ? MessagingModels.BOOKSTORE : MessagingModels.BUYER;
        Optional<String> recipient = fromBuyer ? memberships.ownerEmail(order.tenantId())
                : Optional.ofNullable(order.buyerEmail());
        if (recipient.isEmpty()
                || !repository.claimNotification(order.tenantId(), conversation.id(), otherSide, now,
                now.minus(NOTIFY_WINDOW))) {
            return;
        }
        // El aviso remite a la pagina del pedido (libreria) o a la de pedidos del comprador; nunca lleva el mensaje.
        String path = fromBuyer ? "/orders/" + order.orderId() : "/kits/pedido";
        EmailSender.Notification notification = new EmailSender.Notification(recipient.get(),
                EmailSender.Template.NEW_MESSAGE_ACTIVITY, path);
        AfterCommit.run(() -> {
            try {
                email.send(notification);
            } catch (RuntimeException e) {
                log.warn("No se pudo registrar el aviso de mensaje nuevo ({})", e.getClass().getSimpleName());
            }
        });
    }

    static ConflictException moderationClosed() {
        return new ConflictException(ErrorCodes.CONVERSATION_CLOSED,
                "La administración de KitListo cerró esta conversación después de revisar una denuncia.");
    }

    static boolean writable(OrderRef order, Instant now) {
        if (order.anonymized()) {
            return false;
        }
        return !order.closed() || order.closedAt().plus(WRITE_WINDOW).isAfter(now);
    }

    private boolean writable(OrderRef order) {
        return writable(order, clock.instant());
    }

    private static Instant writableUntil(OrderRef order) {
        return order.closed() && order.closedAt() != null ? order.closedAt().plus(WRITE_WINDOW) : null;
    }

    /** Texto plano de 1 a 1000 caracteres; saltos de linea normalizados. */
    static String normalize(String raw) {
        String body = raw == null ? "" : raw.replace("\r\n", "\n").replace('\r', '\n').strip();
        if (body.isEmpty() || body.length() > MessagingModels.MAX_BODY) {
            throw new InvalidRequestException(ErrorCodes.MESSAGE_INVALID,
                    "El mensaje debe tener entre 1 y " + MessagingModels.MAX_BODY + " caracteres.");
        }
        return body;
    }
}
