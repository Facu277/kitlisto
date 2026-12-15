package com.kitlisto.messaging;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.messaging.MessagingModels.Inquiry;
import com.kitlisto.messaging.MessagingModels.InquiryView;
import com.kitlisto.messaging.MessagingModels.Message;
import com.kitlisto.providers.EmailSender;
import com.kitlisto.shared.AfterCommit;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.tenancy.MembershipDirectory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Reglas de una consulta, comunes a comprador y libreria. Se une a la transaccion de quien llama, ya fijada al tenant
 * de la consulta. Los avisos por email simulado nunca llevan el texto ni datos de la consulta, y salen despues de
 * confirmar la transaccion (como mucho uno cada 15 minutos por consulta y destinatario).
 */
@Component
class InquiryThreads {

    private static final Logger log = LoggerFactory.getLogger(InquiryThreads.class);
    static final String BUYER_PATH = "/kits/consulta";

    private final InquiryRepository inquiries;
    private final MessageRepository messages;
    private final MembershipDirectory memberships;
    private final EmailSender email;
    private final AuditLog audit;
    private final Clock clock;
    private final ConversationReports reports;

    InquiryThreads(InquiryRepository inquiries, MessageRepository messages, MembershipDirectory memberships,
                   EmailSender email, AuditLog audit, Clock clock, ConversationReports reports) {
        this.reports = reports;
        this.inquiries = inquiries;
        this.messages = messages;
        this.memberships = memberships;
        this.email = email;
        this.audit = audit;
        this.clock = clock;
    }

    Instant now() {
        return clock.instant();
    }

    InquiryView view(Inquiry inquiry, String side) {
        List<Message> list = messages.messages(inquiry.tenantId(), inquiry.id());
        long readSeq = MessagingModels.BUYER.equals(side) ? inquiry.buyerReadSeq() : inquiry.bookstoreReadSeq();
        int unread = (int) list.stream().filter(m -> !m.author().equals(side) && m.seq() > readSeq).count();
        return new InquiryView(inquiry, list, unread);
    }

    /** Agrega un mensaje a una consulta abierta (ya bloqueada) y avisa a la otra parte. */
    Message post(Inquiry locked, String side, UUID userId, String body, boolean first) {
        if (locked.moderationClosed()) {
            throw MessageThreads.moderationClosed();
        }
        if (!locked.open()) {
            throw new ConflictException(ErrorCodes.CONVERSATION_CLOSED, "La consulta está cerrada.");
        }
        Instant now = now();
        Message message = messages.insert(locked.tenantId(), locked.id(), side, userId, body, now);
        inquiries.touch(locked.tenantId(), locked.id(), now);
        messages.markRead(locked.tenantId(), locked.id(), side);
        boolean buyer = MessagingModels.BUYER.equals(side);
        if (!first) {
            audit.record(AuditEvent.of("MESSAGE_POSTED", AuditOutcome.SUCCESS, buyer ? ActorType.GUEST : ActorType.USER,
                    locked.tenantId(), userId, "conversation", locked.id(), Map.of("author", side)));
        }
        notifyOtherSide(locked, buyer, now);
        return message;
    }

    MessagingModels.Report report(Inquiry inquiry, String side, UUID userId, MessagingModels.ReportReason reason) {
        return reports.report(inquiry.tenantId(), inquiry.id(), side, userId, reason);
    }

    void markRead(Inquiry inquiry, String side) {
        messages.markRead(inquiry.tenantId(), inquiry.id(), side);
    }

    Inquiry close(Inquiry locked, ActorType actor, UUID userId) {
        if (!locked.open()) {
            return locked;
        }
        Inquiry closed = inquiries.close(locked.tenantId(), locked.id(), now());
        audit.record(AuditEvent.of("INQUIRY_CLOSED", AuditOutcome.SUCCESS, actor, locked.tenantId(), userId,
                "conversation", locked.id(), Map.of()));
        return closed;
    }

    void sendBuyerLink(String recipient, EmailSender.Template template, String token) {
        AfterCommit.run(() -> send(new EmailSender.Notification(recipient, template, BUYER_PATH + "/" + token)));
    }

    private void notifyOtherSide(Inquiry inquiry, boolean fromBuyer, Instant now) {
        String otherSide = fromBuyer ? MessagingModels.BOOKSTORE : MessagingModels.BUYER;
        Optional<String> recipient = fromBuyer ? memberships.ownerEmail(inquiry.tenantId())
                : Optional.ofNullable(inquiry.buyerEmail());
        if (recipient.isEmpty() || !messages.claimNotification(inquiry.tenantId(), inquiry.id(), otherSide, now,
                now.minus(MessageThreads.NOTIFY_WINDOW))) {
            return;
        }
        String path = fromBuyer ? "/inquiries/" + inquiry.id() : BUYER_PATH;
        EmailSender.Notification notification = new EmailSender.Notification(recipient.get(),
                EmailSender.Template.NEW_MESSAGE_ACTIVITY, path);
        AfterCommit.run(() -> send(notification));
    }

    private void send(EmailSender.Notification notification) {
        try {
            email.send(notification);
        } catch (RuntimeException e) {
            log.warn("No se pudo registrar un aviso de consulta ({})", e.getClass().getSimpleName());
        }
    }
}
