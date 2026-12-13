package com.kitlisto.providers.safety;

import com.kitlisto.KitListoApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Complementa {@link ProviderSafetyStartupTest}: otras vias por las que llega la configuracion
 * (JSON, propiedades de sistema, perfil por defecto, include) y que ni el mensaje, ni la cadena de causas,
 * ni la salida de consola del arranque fallido contengan los valores de las credenciales.
 * No usa Testcontainers: la base apunta a un puerto cerrado.
 */
@ExtendWith(OutputCaptureExtension.class)
class ProviderSafetyStartupHardeningTest {

    private static final String SECRET = "valor-secreto-sintetico-a11ce";
    private static final String UNREACHABLE_DB = "--spring.datasource.url=jdbc:postgresql://127.0.0.1:1/inexistente";

    private static Throwable startup(boolean withTestProfile, String... args) {
        String[] allArgs = Arrays.copyOf(args, args.length + 1);
        allArgs[args.length] = UNREACHABLE_DB;
        SpringApplicationBuilder builder = new SpringApplicationBuilder(KitListoApplication.class)
                .web(WebApplicationType.NONE);
        if (withTestProfile) {
            builder.profiles("test");
        }
        return assertThatThrownBy(() -> builder.run(allArgs).close()).actual();
    }

    private static UnsafeProviderConfigurationException unsafeCause(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof UnsafeProviderConfigurationException unsafe) {
                return unsafe;
            }
        }
        throw new AssertionError("El arranque falló por otra causa", failure);
    }

    private static boolean hasUnsafeCause(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof UnsafeProviderConfigurationException) {
                return true;
            }
        }
        return false;
    }

    private static String fullTrace(Throwable failure) {
        StringWriter writer = new StringWriter();
        failure.printStackTrace(new PrintWriter(writer));
        return writer.toString();
    }

    @Test
    void smtpHostFailureDoesNotLeakTheValueInMessageCausesStackTraceNorConsoleOutput(CapturedOutput output) {
        Throwable failure = startup(true, "--SMTP_HOST=" + SECRET, "--spring.mail.password=" + SECRET,
                "--MERCADOPAGO_ACCESS_TOKEN=" + SECRET);

        UnsafeProviderConfigurationException unsafe = unsafeCause(failure);
        assertThat(unsafe.violations()).hasSize(3);
        for (Throwable t = failure; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage())).as(t.getClass().getName()).doesNotContain(SECRET);
        }
        assertThat(fullTrace(failure)).doesNotContain(SECRET);
        assertThat(output.getAll()).doesNotContain(SECRET);
    }

    @Test
    void realModeFailureDoesNotLeakTheValueInConsoleOutput(CapturedOutput output) {
        startup(true, "--kitlisto.providers.mode=real-" + SECRET);

        assertThat(output.getAll()).doesNotContain(SECRET);
    }

    @Test
    void springApplicationJsonWithMailHostAbortsStartup() {
        Throwable failure = startup(true,
                "--spring.application.json={\"spring\":{\"mail\":{\"host\":\"" + SECRET + "\"}}}");

        UnsafeProviderConfigurationException unsafe = unsafeCause(failure);
        assertThat(unsafe.violations()).anyMatch(v -> v.contains("spring.mail.host"));
        assertThat(fullTrace(failure)).doesNotContain(SECRET);
    }

    @Test
    void jvmSystemPropertyWithSmtpHostAbortsStartup() {
        System.setProperty("smtp.host", SECRET);
        try {
            Throwable failure = startup(true);

            UnsafeProviderConfigurationException unsafe = unsafeCause(failure);
            assertThat(unsafe.violations()).anyMatch(v -> v.contains("smtp.host"));
            assertThat(fullTrace(failure)).doesNotContain(SECRET);
        } finally {
            System.clearProperty("smtp.host");
        }
    }

    @Test
    void springProfilesIncludeOfAForbiddenProfileAbortsStartup() {
        Throwable failure = startup(true, "--spring.profiles.include=prod");

        assertThat(unsafeCause(failure).violations()).anyMatch(v -> v.contains("prod"));
    }

    @Test
    void withoutAnyProfileTheDefaultLocalProfileIsAllowedAndStartupGetsPastTheSafetyBarrier() {
        // Sin perfil explicito rige spring.profiles.default=local. El arranque debe llegar hasta la base
        // (que es inalcanzable a proposito): fallar por la base es lo correcto; fallar por la barrera no.
        Throwable failure = startup(false);

        assertThat(hasUnsafeCause(failure))
                .as("el perfil por defecto debe ser 'local' y estar permitido: %s", failure)
                .isFalse();
    }
}
