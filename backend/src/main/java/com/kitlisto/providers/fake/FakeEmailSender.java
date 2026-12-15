package com.kitlisto.providers.fake;

import com.kitlisto.providers.EmailSender;
import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.SimulatedMailbox;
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
public class FakeEmailSender implements EmailSender, SimulatedMailbox, FakeProvider {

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

    @Override
    public List<Entry> recent(int limit) {
        int max = Math.max(0, Math.min(limit, MAX_RECENT));
        List<Entry> result = new ArrayList<>(max);
        var it = outbox.descendingIterator();
        while (it.hasNext() && result.size() < max) {
            OutboxEntry e = it.next();
            result.add(new Entry(e.recipient(), templateOf(e.subject()), e.actionUrl(), e.sentAt()));
        }
        return result;
    }

    /** El asunto identifica la plantilla (son únicos: lo verifica FakeEmailNoBodyTest). */
    private static Template templateOf(String subject) {
        for (Template t : Template.values()) {
            if (t.subject().equals(subject)) {
                return t;
            }
        }
        throw new IllegalStateException("asunto sin plantilla");
    }

    public void clear() {
        outbox.clear();
    }
}
