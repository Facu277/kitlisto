package com.kitlisto.providers.safety;

import com.kitlisto.providers.PaymentProvider;
import com.kitlisto.providers.fake.FakeProvidersConfiguration;
import com.kitlisto.providers.time.ClockConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prueba la segunda barrera (beans + entorno) sin base de datos.
 */
class ProviderSafetyGuardTest {

    private static final String SECRET = "valor-secreto-sintetico-77c1";

    /** Perfil test y sin las fuentes de propiedades del sistema, para que la prueba sea hermética. */
    private static void testProfileOnly(ConfigurableApplicationContext context) {
        ConfigurableEnvironment environment = context.getEnvironment();
        environment.getPropertySources().remove("systemProperties");
        environment.getPropertySources().remove("systemEnvironment");
        environment.setActiveProfiles("test");
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(ProviderSafetyGuardTest::testProfileOnly)
            .withUserConfiguration(FakeProvidersConfiguration.class, ClockConfiguration.class,
                    ProviderSafetyGuard.class);

    private static PaymentProvider realLookingPaymentProvider() {
        return new PaymentProvider() {
            @Override
            public Result charge(Request request) {
                throw new UnsupportedOperationException("simula un gateway real");
            }

            @Override
            public Result refund(String paymentReference) {
                throw new UnsupportedOperationException("simula un gateway real");
            }
        };
    }

    private static UnsafeProviderConfigurationException unsafeCause(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof UnsafeProviderConfigurationException unsafe) {
                return unsafe;
            }
        }
        throw new AssertionError("No se encontró UnsafeProviderConfigurationException en la cadena de causas", failure);
    }

    @Test
    void startsWithOnlyFakeProvidersInTestProfile() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ProviderSafetyGuard.class);
            for (Class<?> port : ProviderSafetyCheck.PROVIDER_PORTS) {
                assertThat(context.getBeansOfType(port)).as(port.getSimpleName()).hasSize(1);
            }
        });
    }

    @Test
    void failsWhenAnAdditionalNonFakePaymentProviderIsRegistered() {
        runner.withBean("realPaymentProvider", PaymentProvider.class, ProviderSafetyGuardTest::realLookingPaymentProvider)
                .run(context -> {
                    assertThat(context).hasFailed();
                    UnsafeProviderConfigurationException failure = unsafeCause(context.getStartupFailure());
                    assertThat(failure.violations()).anyMatch(v -> v.contains("realPaymentProvider"));
                });
    }

    @Test
    void failsWhenTheFakeIsReplacedByANonFakeProvider() {
        // Sin FakeProvidersConfiguration: el único PaymentProvider es "real" y el resto de puertos falta.
        new ApplicationContextRunner()
                .withInitializer(ProviderSafetyGuardTest::testProfileOnly)
                .withUserConfiguration(ClockConfiguration.class, ProviderSafetyGuard.class)
                .withBean("paymentProvider", PaymentProvider.class, ProviderSafetyGuardTest::realLookingPaymentProvider)
                .run(context -> {
                    assertThat(context).hasFailed();
                    UnsafeProviderConfigurationException failure = unsafeCause(context.getStartupFailure());
                    assertThat(failure.violations())
                            .anyMatch(v -> v.contains("'paymentProvider'") && v.contains("no es un proveedor fake"));
                });
    }

    @Test
    void failsWhenAPortHasNoImplementation() {
        new ApplicationContextRunner()
                .withInitializer(ProviderSafetyGuardTest::testProfileOnly)
                .withUserConfiguration(ProviderSafetyGuard.class)
                .run(context -> {
                    assertThat(context).hasFailed();
                    UnsafeProviderConfigurationException failure = unsafeCause(context.getStartupFailure());
                    assertThat(failure.violations()).hasSize(ProviderSafetyCheck.PROVIDER_PORTS.size());
                    assertThat(failure.violations()).allMatch(v -> v.startsWith("Falta implementación fake para "));
                });
    }

    @Test
    void failsWhenSmtpConfigurationIsPresentAndDoesNotLeakTheValue() {
        runner.withPropertyValues("spring.mail.host=" + SECRET)
                .run(context -> {
                    assertThat(context).hasFailed();
                    UnsafeProviderConfigurationException failure = unsafeCause(context.getStartupFailure());
                    assertThat(failure.violations()).anyMatch(v -> v.contains("spring.mail.host"));
                    assertThat(failure.getMessage()).doesNotContain(SECRET);
                });
    }

    @Test
    void failsWhenProfileIsNotAllowed() {
        new ApplicationContextRunner()
                .withInitializer(context -> {
                    testProfileOnly(context);
                    context.getEnvironment().setActiveProfiles("prod");
                })
                .withUserConfiguration(FakeProvidersConfiguration.class, ClockConfiguration.class,
                        ProviderSafetyGuard.class)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(unsafeCause(context.getStartupFailure()).violations())
                            .anyMatch(v -> v.contains("prod"));
                });
    }
}
