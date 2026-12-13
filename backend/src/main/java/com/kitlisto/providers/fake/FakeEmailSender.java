package com.kitlisto.providers.fake;

import com.kitlisto.providers.EmailSender;
import com.kitlisto.providers.FakeProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Buzón local en memoria. No usa SMTP ni APIs. El log no incluye el destinatario.
 */
public class FakeEmailSender implements EmailSender, FakeProvider {

    private static final Logger log = LoggerFactory.getLogger(FakeEmailSender.class);
    static final int MAX_OUTBOX = 500;

    private final Clock clock;
    private final Deque<OutboxEntry> outbox = new ConcurrentLinkedDeque<>();

    public FakeEmailSender(Clock clock) {
        this.clock = clock;
    }

    public record OutboxEntry(String recipient, String subject, String text, String actionUrl, Instant sentAt) {
    }

    @Override
    public void send(Notification notification) {
        Template template = notification.template();
        outbox.addLast(new OutboxEntry(notification.recipient(), template.subject(), template.text(),
                notification.actionUrl(), clock.instant()));
        while (outbox.size() > MAX_OUTBOX) {
            outbox.pollFirst();
        }
        log.info("Email simulado template={} (no enviado)", template);
    }

    public List<OutboxEntry> outbox() {
        return new ArrayList<>(outbox);
    }

    public void clear() {
        outbox.clear();
    }
}
