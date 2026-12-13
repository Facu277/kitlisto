package com.kitlisto.providers.fake;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.kitlisto.providers.EmailSender;
import com.kitlisto.providers.EmailSender.Notification;
import com.kitlisto.providers.EmailSender.Template;
import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.fake.FakeEmailSender.OutboxEntry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import java.lang.reflect.RecordComponent;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FakeEmailSenderTest {

    private static final Instant NOW = Instant.parse("2026-03-10T12:00:00Z");
    private static final String RECIPIENT = "familia.demo@example.test";

    private final FakeEmailSender sender = new FakeEmailSender(Clock.fixed(NOW, ZoneOffset.UTC));
    private ListAppender<ILoggingEvent> logAppender;
    private Logger senderLogger;

    @BeforeEach
    void attachLogAppender() {
        senderLogger = (Logger) LoggerFactory.getLogger(FakeEmailSender.class);
        logAppender = new ListAppender<>();
        logAppender.start();
        senderLogger.addAppender(logAppender);
    }

    @AfterEach
    void detachLogAppender() {
        senderLogger.detachAppender(logAppender);
    }

    @Test
    void isAFakeProvider() {
        assertThat(sender).isInstanceOf(FakeProvider.class).isInstanceOf(EmailSender.class);
    }

    @Test
    void notificationHasNoFieldForMessageBody() {
        Set<String> components = Arrays.stream(Notification.class.getRecordComponents())
                .map(RecordComponent::getName).collect(Collectors.toSet());

        assertThat(components).containsExactlyInAnyOrder("recipient", "template", "actionUrl");
        assertThat(components).doesNotContain("body", "message", "content", "text", "html");
        for (RecordComponent component : Notification.class.getRecordComponents()) {
            assertThat(component.getType()).as(component.getName()).isNotEqualTo(CharSequence.class);
        }
    }

    @Test
    void outboxContainsOnlyTemplateTextSubjectAndLink() {
        sender.send(new Notification(RECIPIENT, Template.NEW_MESSAGE_ACTIVITY, "/conversaciones/123"));

        List<OutboxEntry> outbox = sender.outbox();
        assertThat(outbox).hasSize(1);
        OutboxEntry entry = outbox.getFirst();
        assertThat(entry.recipient()).isEqualTo(RECIPIENT);
        assertThat(entry.subject()).isEqualTo(Template.NEW_MESSAGE_ACTIVITY.subject());
        assertThat(entry.text()).isEqualTo(Template.NEW_MESSAGE_ACTIVITY.text());
        assertThat(entry.actionUrl()).isEqualTo("/conversaciones/123");
        assertThat(entry.sentAt()).isEqualTo(NOW);
    }

    @Test
    void everyTemplateHasFixedNonBlankTexts() {
        for (Template template : Template.values()) {
            assertThat(template.subject()).isNotBlank();
            assertThat(template.text()).isNotBlank();
        }
    }

    @Test
    void outboxIsADefensiveCopyAndCanBeCleared() {
        sender.send(new Notification(RECIPIENT, Template.ORDER_STATUS_CHANGED, "/pedidos/1"));

        sender.outbox().clear();
        assertThat(sender.outbox()).hasSize(1);

        sender.clear();
        assertThat(sender.outbox()).isEmpty();
    }

    @Test
    void outboxKeepsOnlyTheLatest500Entries() {
        for (int i = 0; i < FakeEmailSender.MAX_OUTBOX + 25; i++) {
            sender.send(new Notification(RECIPIENT, Template.NEW_MESSAGE_ACTIVITY, "/conversaciones/" + i));
        }

        List<OutboxEntry> outbox = sender.outbox();
        assertThat(outbox).hasSize(FakeEmailSender.MAX_OUTBOX);
        assertThat(outbox.getFirst().actionUrl()).isEqualTo("/conversaciones/25");
        assertThat(outbox.getLast().actionUrl()).isEqualTo("/conversaciones/" + (FakeEmailSender.MAX_OUTBOX + 24));
    }

    @Test
    void logDoesNotIncludeRecipientNorLink() {
        sender.send(new Notification(RECIPIENT, Template.NEW_MESSAGE_ACTIVITY, "/conversaciones/secreto-77"));

        assertThat(logAppender.list).isNotEmpty();
        for (ILoggingEvent event : logAppender.list) {
            assertThat(event.getFormattedMessage())
                    .doesNotContain(RECIPIENT).doesNotContain("example.test").doesNotContain("secreto-77");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"sin-arroba", ""})
    void invalidRecipientsAreRejected(String recipient) {
        assertThatThrownBy(() -> new Notification(recipient, Template.NEW_MESSAGE_ACTIVITY, "/x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Notification(null, Template.NEW_MESSAGE_ACTIVITY, "/x"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://externo.example.test/x", "//externo.example.test", "conversaciones/1", ""})
    void nonRelativeActionUrlsAreRejected(String url) {
        assertThatThrownBy(() -> new Notification(RECIPIENT, Template.NEW_MESSAGE_ACTIVITY, url))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Notification(RECIPIENT, Template.NEW_MESSAGE_ACTIVITY, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void templateIsMandatory() {
        assertThatThrownBy(() -> new Notification(RECIPIENT, null, "/x")).isInstanceOf(NullPointerException.class);
    }
}
