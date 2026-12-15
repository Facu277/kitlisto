package com.kitlisto.providers.fake;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.kitlisto.providers.EmailSender;
import com.kitlisto.providers.EmailSender.Notification;
import com.kitlisto.providers.EmailSender.Template;
import com.kitlisto.providers.SimulatedMailbox;
import com.kitlisto.providers.fake.FakeEmailSender.OutboxEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Caso 13 de docs/product/11_pruebas_aceptacion.md: el email fake no contiene el cuerpo del mensaje.
 * Complementa FakeEmailSenderTest verificando la forma del puerto completo (no hay ningun camino que reciba
 * texto libre), el contenido del buzon para todas las plantillas y los logs, y el uso concurrente.
 */
class FakeEmailNoBodyTest {

    private static final Instant NOW = Instant.parse("2026-03-10T12:00:00Z");
    private static final String RECIPIENT = "cliente.demo@example.test";

    private final FakeEmailSender sender = new FakeEmailSender(Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void thePortOnlyAcceptsAStructuredNotification() {
        List<Method> publicMethods = Arrays.stream(EmailSender.class.getMethods())
                .filter(m -> !Modifier.isStatic(m.getModifiers())).toList();

        assertThat(publicMethods).hasSize(1);
        assertThat(publicMethods.getFirst().getName()).isEqualTo("send");
        assertThat(publicMethods.getFirst().getParameterTypes()).containsExactly(Notification.class);
    }

    @Test
    void fakeImplementationExposesNoSendOverloadWithFreeText() {
        List<Method> sendMethods = Arrays.stream(FakeEmailSender.class.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers()) && m.getName().toLowerCase().contains("send"))
                .toList();

        assertThat(sendMethods).hasSize(1);
        assertThat(sendMethods.getFirst().getParameterTypes()).containsExactly(Notification.class);
    }

    @Test
    void notificationConstructorTakesOnlyRecipientTemplateAndRelativeLink() {
        Constructor<?>[] constructors = Notification.class.getDeclaredConstructors();

        assertThat(constructors).hasSize(1);
        assertThat(constructors[0].getParameterTypes()).containsExactly(String.class, Template.class, String.class);
    }

    @Test
    void outboxEntryRecordsOnlyEnvelopeAndFixedTemplateText() {
        Set<String> components = Arrays.stream(OutboxEntry.class.getRecordComponents())
                .map(RecordComponent::getName).collect(Collectors.toSet());

        assertThat(components).containsExactlyInAnyOrder("recipient", "subject", "text", "actionUrl", "sentAt");
    }

    @Test
    void templateEnumHasOnlyTheTwoAgreedNotificationKinds() {
        assertThat(Template.values()).containsExactlyInAnyOrder(
                Template.NEW_MESSAGE_ACTIVITY, Template.ORDER_CREATED, Template.ORDER_STATUS_CHANGED,
                Template.ORDER_LINK_RESENT, Template.INQUIRY_CREATED, Template.INQUIRY_LINK_RESENT,
                Template.ACCOUNT_INVITATION);
    }

    @ParameterizedTest
    @EnumSource(Template.class)
    void templateTextsAreFixedPlainTextWithoutPlaceholdersOrMarkup(Template template) {
        for (String value : List.of(template.subject(), template.text())) {
            assertThat(value).isNotBlank()
                    .doesNotContain("{").doesNotContain("}").doesNotContain("%s").doesNotContain("$")
                    .doesNotContain("<").doesNotContain(">").doesNotContain("\n").doesNotContain("\r");
        }
        assertThat(template.text().length()).as("el texto es un aviso corto, no un mensaje").isLessThan(200);
    }

    @ParameterizedTest
    @EnumSource(Template.class)
    void outboxEntryTextAndSubjectAreExactlyTheTemplateWhateverTheLink(Template template) {
        sender.send(new Notification(RECIPIENT, template, "/conversaciones/7"));
        sender.send(new Notification(RECIPIENT, template, "/pedidos/99"));

        assertThat(sender.outbox()).hasSize(2).allSatisfy(entry -> {
            assertThat(entry.subject()).isEqualTo(template.subject());
            assertThat(entry.text()).isEqualTo(template.text());
        });
    }

    @Test
    void renderedOutboxContainsNoTextOtherThanEnvelopeAndTemplates() {
        sender.send(new Notification(RECIPIENT, Template.NEW_MESSAGE_ACTIVITY, "/conversaciones/7"));

        String rendered = sender.outbox().toString();
        String expected = new OutboxEntry(RECIPIENT, Template.NEW_MESSAGE_ACTIVITY.subject(),
                Template.NEW_MESSAGE_ACTIVITY.text(), "/conversaciones/7", NOW).toString();
        assertThat(rendered).isEqualTo("[" + expected + "]");
    }

    @ParameterizedTest
    @EnumSource(Template.class)
    void logsOfEveryTemplateContainNeitherRecipientNorLinkNorTemplateText(Template template) {
        Logger logger = (Logger) LoggerFactory.getLogger(FakeEmailSender.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            sender.send(new Notification(RECIPIENT, template, "/conversaciones/enlace-sensible-31"));
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).isNotEmpty();
        for (ILoggingEvent event : appender.list) {
            assertThat(event.getFormattedMessage())
                    .doesNotContain(RECIPIENT).doesNotContain("enlace-sensible-31")
                    .doesNotContain(template.text()).doesNotContain(template.subject());
            assertThat(event.getThrowableProxy()).isNull();
        }
    }

    @Test
    void concurrentSendsKeepTheOutboxBoundedAndBodyFree() throws Exception {
        int threads = 8;
        int perThread = 200;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            for (int t = 0; t < threads; t++) {
                int id = t;
                pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        sender.send(new Notification(RECIPIENT, Template.values()[(id + i) % 2], "/pedidos/" + id));
                    }
                    return null;
                });
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(sender.outbox().size()).isBetween(FakeEmailSender.MAX_OUTBOX - threads, FakeEmailSender.MAX_OUTBOX);
        Set<String> allowedTexts = Arrays.stream(Template.values()).map(Template::text).collect(Collectors.toSet());
        assertThat(sender.outbox()).allSatisfy(entry -> assertThat(allowedTexts).contains(entry.text()));
    }

    @Test
    void everyTemplateHasADistinctSubjectSoTheMailboxCanIdentifyIt() {
        assertThat(Arrays.stream(Template.values()).map(Template::subject).distinct().count())
                .isEqualTo(Template.values().length);
    }

    @Test
    void theSimulatedMailboxListsTheNewestFirstWithinTheLimitAndWithoutText() {
        sender.send(new Notification(RECIPIENT, Template.ORDER_CREATED, "/kits/pedido/uno"));
        sender.send(new Notification(RECIPIENT, Template.ACCOUNT_INVITATION, "/activar/dos"));
        sender.send(new Notification(RECIPIENT, Template.ORDER_LINK_RESENT, "/kits/pedido/tres"));

        List<SimulatedMailbox.Entry> recent = sender.recent(2);
        assertThat(recent).extracting(SimulatedMailbox.Entry::actionUrl).containsExactly("/kits/pedido/tres", "/activar/dos");
        assertThat(recent).extracting(SimulatedMailbox.Entry::template)
                .containsExactly(Template.ORDER_LINK_RESENT, Template.ACCOUNT_INVITATION);
        assertThat(Arrays.stream(SimulatedMailbox.Entry.class.getRecordComponents()).map(RecordComponent::getName))
                .as("sin campo de texto ni cuerpo").containsExactlyInAnyOrder("recipient", "template", "actionUrl", "sentAt");
        assertThat(sender.recent(1_000)).hasSize(3);
        assertThat(sender.recent(-1)).isEmpty();
    }
}
