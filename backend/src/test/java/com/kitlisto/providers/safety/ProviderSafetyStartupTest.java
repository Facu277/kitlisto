package com.kitlisto.providers.safety;

import com.kitlisto.KitListoApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Arranque real de la aplicación con configuración de servicios externos: debe abortar en el
 * EnvironmentPostProcessor, antes de crear ningún bean y de conectarse a la base de datos.
 * No necesita Testcontainers: la URL de base de datos apunta a un puerto cerrado a propósito;
 * si el arranque llegara a intentar conectar, el error sería otro y la prueba fallaría.
 */
class ProviderSafetyStartupTest {

    private static final String SECRET = "valor-secreto-sintetico-5d2e";
    private static final String UNREACHABLE_DB = "--spring.datasource.url=jdbc:postgresql://127.0.0.1:1/inexistente";

    private static Throwable startupFailure(String... args) {
        String[] allArgs = Arrays.copyOf(args, args.length + 1);
        allArgs[args.length] = UNREACHABLE_DB;
        return catchThrowable(allArgs);
    }

    private static Throwable catchThrowable(String[] args) {
        return assertThatThrownBy(() -> new SpringApplicationBuilder(KitListoApplication.class)
                .web(WebApplicationType.NONE)
                .profiles("test")
                .run(args).close())
                .actual();
    }

    private static UnsafeProviderConfigurationException unsafeCause(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof UnsafeProviderConfigurationException unsafe) {
                return unsafe;
            }
        }
        throw new AssertionError("El arranque falló por otra causa", failure);
    }

    private static boolean failedInsideEnvironmentPostProcessor(UnsafeProviderConfigurationException failure) {
        return Arrays.stream(failure.getStackTrace())
                .anyMatch(e -> e.getClassName().equals(ProviderSafetyEnvironmentPostProcessor.class.getName()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"spring.mail.host", "SMTP_HOST", "MERCADOPAGO_ACCESS_TOKEN", "AWS_SECRET_ACCESS_KEY"})
    void externalServiceConfigurationAbortsStartupBeforeTheDatabase(String property) {
        Throwable failure = startupFailure("--" + property + "=" + SECRET);

        UnsafeProviderConfigurationException unsafe = unsafeCause(failure);
        assertThat(failedInsideEnvironmentPostProcessor(unsafe))
                .as("debe fallar en ProviderSafetyEnvironmentPostProcessor, antes de crear beans")
                .isTrue();
        assertThat(unsafe.violations()).anyMatch(v -> v.contains(property));
        assertThat(unsafe.getMessage()).doesNotContain(SECRET);
    }

    @Test
    void realProvidersModeAbortsStartupBeforeTheDatabase() {
        UnsafeProviderConfigurationException unsafe =
                unsafeCause(startupFailure("--kitlisto.providers.mode=real"));

        assertThat(failedInsideEnvironmentPostProcessor(unsafe)).isTrue();
        assertThat(unsafe.violations()).anyMatch(v -> v.contains("kitlisto.providers.mode"));
    }

    @Test
    void nonAllowedProfileAbortsStartupBeforeTheDatabase() {
        UnsafeProviderConfigurationException unsafe =
                unsafeCause(startupFailure("--spring.profiles.active=test,prod"));

        assertThat(failedInsideEnvironmentPostProcessor(unsafe)).isTrue();
        assertThat(unsafe.violations()).anyMatch(v -> v.contains("prod"));
    }
}
