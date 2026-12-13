package com.kitlisto.providers.safety;

import com.kitlisto.KitListoApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.mock.env.MockEnvironment;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * La configuracion de 1b (usuarios/claves de base de datos para app y migrador, clave HMAC, contrasena de datos
 * sinteticos, sesiones) no debe disparar la guarda de "solo proveedores fake", y una variable SMTP/pagos con aspecto
 * real debe seguir abortando el arranque aunque convivan con esa configuracion.
 */
class ProviderSafetyIdentityConfigTest {

    private static final String DB_PASSWORD = "clave-bd-sintetica-7c1d";
    private static final String SMTP_VALUE = "valor-secreto-sintetico-b72e";
    private static final String UNREACHABLE_DB = "--spring.datasource.url=jdbc:postgresql://127.0.0.1:1/inexistente";

    private static MockEnvironment identityEnvironment() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("test");
        env.setProperty("spring.datasource.url", "jdbc:postgresql://localhost:5434/kitlisto");
        env.setProperty("spring.datasource.username", "kitlisto_app");
        env.setProperty("spring.datasource.password", DB_PASSWORD);
        env.setProperty("spring.flyway.user", "kitlisto_migrator");
        env.setProperty("spring.flyway.password", DB_PASSWORD);
        env.setProperty("spring.flyway.locations", "classpath:db/migration");
        env.setProperty("spring.session.timeout", "30m");
        env.setProperty("spring.session.jdbc.initialize-schema", "never");
        env.setProperty("spring.jackson.deserialization.fail-on-unknown-properties", "true");
        env.setProperty("KITLISTO_APP_USER", "kitlisto_app");
        env.setProperty("KITLISTO_APP_PASSWORD", DB_PASSWORD);
        env.setProperty("KITLISTO_MIGRATOR_USER", "kitlisto_migrator");
        env.setProperty("KITLISTO_MIGRATOR_PASSWORD", DB_PASSWORD);
        env.setProperty("KITLISTO_AUDIT_HMAC_KEY", "clave-hmac-sintetica-0123456789abcdef0123");
        env.setProperty("KITLISTO_SEED_PASSWORD", "Semilla-Sintetica-123");
        env.setProperty("KITLISTO_DB_HOST", "localhost");
        env.setProperty("KITLISTO_PROVIDERS_MODE", "fake");
        env.setProperty("kitlisto.audit.hmac-key", "clave-hmac-sintetica-0123456789abcdef0123");
        env.setProperty("kitlisto.seed.password", "Semilla-Sintetica-123");
        return env;
    }

    @Test
    void flywayUserPasswordAndIdentityConfigurationDoNotTripTheGuard() {
        assertThat(ProviderSafetyCheck.environmentViolations(identityEnvironment())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "test", "demo"})
    void identityConfigurationPassesInEveryAllowedProfile(String profile) {
        MockEnvironment env = identityEnvironment();
        env.setActiveProfiles(profile);
        assertThat(ProviderSafetyCheck.environmentViolations(env)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"SMTP_HOST", "SPRING_MAIL_HOST", "spring.mail.host", "SENDGRID_API_KEY", "MERCADOPAGO_ACCESS_TOKEN"})
    void aRealLookingExternalServiceVariableStillFailsAlongsideTheIdentityConfiguration(String property) {
        MockEnvironment env = identityEnvironment();
        env.setProperty(property, SMTP_VALUE);

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).hasSize(1);
        assertThat(violations.get(0)).contains(property).doesNotContain(SMTP_VALUE).doesNotContain(DB_PASSWORD);
    }

    @Test
    void aFlywayUrlOutsideTheLocalMachineIsStillRejectedAndNeverEchoesTheCredentials() {
        MockEnvironment env = identityEnvironment();
        env.setProperty("spring.flyway.url", "jdbc:postgresql://db.produccion.example.com:5432/kitlisto");

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).hasSize(1);
        assertThat(violations.get(0)).contains("spring.flyway.url").doesNotContain("produccion").doesNotContain(DB_PASSWORD);
    }

    // ------------------------------------------------------------------ arranque real (sin base de datos)

    private static Throwable startup(String... args) {
        List<String> all = new ArrayList<>(Arrays.asList(args));
        all.add(UNREACHABLE_DB);
        all.add("--spring.flyway.user=kitlisto_migrator");
        all.add("--spring.flyway.password=" + DB_PASSWORD);
        all.add("--spring.datasource.username=kitlisto_app");
        all.add("--spring.datasource.password=" + DB_PASSWORD);
        return assertThatThrownBy(() -> new SpringApplicationBuilder(KitListoApplication.class)
                .web(WebApplicationType.NONE).profiles("test").run(all.toArray(String[]::new)).close()).actual();
    }

    private static UnsafeProviderConfigurationException unsafeCause(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof UnsafeProviderConfigurationException unsafe) {
                return unsafe;
            }
        }
        return null;
    }

    @Test
    void startupWithFlywayCredentialsPassesTheGuardAndFailsOnlyWhenReachingTheDatabase() {
        Throwable failure = startup();

        assertThat(unsafeCause(failure)).as("la guarda no debe abortar por spring.flyway.user/password").isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"SMTP_HOST", "SPRING_MAIL_HOST", "spring.mail.host", "SENDGRID_API_KEY", "STRIPE_SECRET_KEY"})
    void startupWithFlywayCredentialsAndARealLookingServiceAbortsInTheEnvironmentPostProcessor(String property) {
        Throwable failure = startup("--" + property + "=" + SMTP_VALUE);

        UnsafeProviderConfigurationException unsafe = unsafeCause(failure);
        assertThat(unsafe).as("debe abortar por la guarda").isNotNull();
        assertThat(Arrays.stream(unsafe.getStackTrace()).map(StackTraceElement::getClassName))
                .contains(ProviderSafetyEnvironmentPostProcessor.class.getName());
        assertThat(unsafe.violations()).anyMatch(v -> v.contains(property));
        assertThat(String.valueOf(unsafe.getMessage())).doesNotContain(SMTP_VALUE).doesNotContain(DB_PASSWORD);
    }
}
