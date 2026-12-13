package com.kitlisto.providers.fake;

import com.kitlisto.providers.EmailSender;
import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.FileStorage;
import com.kitlisto.providers.PaymentProvider;
import com.kitlisto.providers.SubscriptionProvider;
import com.kitlisto.providers.WhatsAppLinkGenerator;
import com.kitlisto.providers.safety.ProviderSafetyCheck;
import com.kitlisto.providers.safety.ProviderSafetyGuard;
import com.kitlisto.providers.time.ClockConfiguration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Criterio 1a-3 sin base de datos: en cada perfil permitido, el contexto con el guard activo tiene exactamente
 * una implementacion por puerto y es Fake* del paquete providers.fake. Ademas se usan los puertos a traves de
 * los beans (como los usaran los demas modulos): sin red, sin datos reales.
 */
class FakeProvidersProfilesTest {

    private static ApplicationContextRunner runnerFor(String profile) {
        return new ApplicationContextRunner()
                .withInitializer(context -> {
                    context.getEnvironment().getPropertySources().remove("systemProperties");
                    context.getEnvironment().getPropertySources().remove("systemEnvironment");
                    context.getEnvironment().setActiveProfiles(profile);
                })
                .withUserConfiguration(FakeProvidersConfiguration.class, ClockConfiguration.class,
                        ProviderSafetyGuard.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "test", "demo"})
    void everyPortHasExactlyOneFakeImplementationInAllowedProfiles(String profile) {
        runnerFor(profile).run(context -> {
            assertThat(context).hasNotFailed();
            for (Class<?> port : ProviderSafetyCheck.PROVIDER_PORTS) {
                assertThat(context.getBeansOfType(port)).as("%s en perfil %s", port.getSimpleName(), profile)
                        .hasSize(1)
                        .allSatisfy((name, bean) -> {
                            assertThat(bean).isInstanceOf(FakeProvider.class);
                            assertThat(bean.getClass().getSimpleName()).startsWith("Fake");
                            assertThat(bean.getClass().getPackageName()).isEqualTo("com.kitlisto.providers.fake");
                        });
            }
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "test", "demo"})
    void fakeProvidersWorkThroughThePortsWithSyntheticData(String profile) {
        runnerFor(profile).run(context -> {
            PaymentProvider payments = context.getBean(PaymentProvider.class);
            EmailSender email = context.getBean(EmailSender.class);
            WhatsAppLinkGenerator whatsApp = context.getBean(WhatsAppLinkGenerator.class);
            FileStorage storage = context.getBean(FileStorage.class);
            SubscriptionProvider subscriptions = context.getBean(SubscriptionProvider.class);

            assertThat(payments.charge(new PaymentProvider.Request(
                    UUID.randomUUID(), new BigDecimal("100.00"), "ARS", "perfil-" + profile)).status())
                    .isEqualTo(PaymentProvider.Status.APPROVED);

            email.send(new EmailSender.Notification("demo@example.test",
                    EmailSender.Template.ORDER_STATUS_CHANGED, "/pedidos/1"));
            assertThat(((FakeEmailSender) email).outbox()).hasSize(1);

            assertThat(whatsApp.generate("5493880000000", "Hola").url()).startsWith("https://wa.me/5493880000000?text=");

            FileStorage.StoredFile stored = storage.store("text/csv", new byte[]{1, 2});
            assertThat(storage.read(stored.key())).isPresent();

            assertThat(subscriptions.current(UUID.randomUUID()).status()).isEqualTo(SubscriptionProvider.Status.NONE);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production", "staging", "pre", "live"})
    void anyOtherProfileIsRejectedByTheGuard(String profile) {
        runnerFor(profile).run(context -> assertThat(context).hasFailed());
    }
}
