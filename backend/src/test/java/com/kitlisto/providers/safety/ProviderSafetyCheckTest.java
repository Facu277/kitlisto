package com.kitlisto.providers.safety;

import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.PaymentProvider;
import com.kitlisto.providers.fake.FakePaymentProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ProviderSafetyCheckTest {

    private static final String SECRET = "valor-secreto-sintetico-9f3a";

    private static MockEnvironment testEnvironment() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("test");
        return env;
    }

    @Test
    void cleanEnvironmentWithTestProfilePasses() {
        MockEnvironment env = testEnvironment();
        env.setProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/kitlisto");
        env.setProperty("kitlisto.providers.mode", "fake");

        assertThat(ProviderSafetyCheck.environmentViolations(env)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "test", "demo"})
    void allowedProfilesPass(String profile) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profile);

        assertThat(ProviderSafetyCheck.environmentViolations(env)).isEmpty();
    }

    @Test
    void defaultProfileIsEvaluatedWhenNoProfileIsActive() {
        MockEnvironment env = new MockEnvironment();
        env.setDefaultProfiles("local");
        assertThat(ProviderSafetyCheck.environmentViolations(env)).isEmpty();

        MockEnvironment withUnknownDefault = new MockEnvironment();
        withUnknownDefault.setDefaultProfiles("prod");
        assertThat(ProviderSafetyCheck.environmentViolations(withUnknownDefault)).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({
            "spring.mail.host",
            "SPRING_MAIL_HOST",
            "SMTP_PASSWORD",
            "smtp.host",
            "MERCADOPAGO_ACCESS_TOKEN",
            "mercadopago.access-token",
            "STRIPE_SECRET_KEY",
            "AWS_ACCESS_KEY_ID",
            "AWS_SECRET_ACCESS_KEY",
            "TWILIO_AUTH_TOKEN",
            "SENDGRID_API_KEY",
            "kitlisto.providers.payment.api-key",
            "KITLISTO_PROVIDERS_EMAIL_HOST"
    })
    void externalServiceConfigurationIsAViolationAndDoesNotLeakTheValue(String property) {
        MockEnvironment env = testEnvironment();
        env.setProperty(property, SECRET);

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).hasSize(1);
        assertThat(violations.getFirst()).contains(property);
        assertThat(String.join("|", violations)).doesNotContain(SECRET);
        assertThat(new UnsafeProviderConfigurationException(violations).getMessage()).doesNotContain(SECRET);
    }

    @Test
    void realProvidersModeIsAViolationWithoutLeakingTheValue() {
        MockEnvironment env = testEnvironment();
        env.setProperty("kitlisto.providers.mode", "real");

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).hasSize(1);
        assertThat(violations.getFirst()).contains("kitlisto.providers.mode").doesNotContain("real");
    }

    @Test
    void modeFakeIsCaseInsensitiveAndEnvVarStyleWorks() {
        MockEnvironment env = testEnvironment();
        env.setProperty("KITLISTO_PROVIDERS_MODE", "FAKE");
        assertThat(ProviderSafetyCheck.environmentViolations(env)).isEmpty();

        env.setProperty("KITLISTO_PROVIDERS_MODE", "live");
        assertThat(ProviderSafetyCheck.environmentViolations(env)).hasSize(1);
    }

    @Test
    void prodProfileIsAViolation() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).hasSize(1);
        assertThat(violations.getFirst()).contains("prod");
    }

    @Test
    void oneForbiddenProfileAmongAllowedOnesIsStillAViolation() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("test", "staging");

        assertThat(ProviderSafetyCheck.environmentViolations(env)).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void emptyOrBlankValuesDoNotCount(String blank) {
        MockEnvironment env = testEnvironment();
        env.setProperty("spring.mail.host", blank);
        env.setProperty("SMTP_PASSWORD", blank);
        env.setProperty("MERCADOPAGO_ACCESS_TOKEN", blank);
        env.setProperty("AWS_SECRET_ACCESS_KEY", blank);
        env.setProperty("kitlisto.providers.payment.api-key", blank);
        env.setProperty("kitlisto.providers.mode", blank);

        assertThat(ProviderSafetyCheck.environmentViolations(env)).isEmpty();
    }

    @Test
    void unrelatedPropertiesDoNotTriggerViolations() {
        MockEnvironment env = testEnvironment();
        env.setProperty("spring.application.name", "kitlisto");
        env.setProperty("KITLISTO_DB_PASSWORD", SECRET);
        env.setProperty("server.port", "0");

        assertThat(ProviderSafetyCheck.environmentViolations(env)).isEmpty();
    }

    @Test
    void multipleViolationsAreAllReportedWithoutValues() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        env.setProperty("SMTP_PASSWORD", SECRET);
        env.setProperty("STRIPE_API_KEY", SECRET);

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).hasSize(3);
        assertThat(String.join("|", violations)).doesNotContain(SECRET);
    }

    @Test
    void beanViolationsFlagNonFakeProvidersOnly() {
        PaymentProvider notFake = new PaymentProvider() {
            @Override
            public Result charge(Request request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Result refund(String paymentReference) {
                throw new UnsupportedOperationException();
            }
        };
        // Un fake genuino (paquete providers.fake) es admisible.
        FakePaymentProvider genuineFake = new FakePaymentProvider(Clock.systemUTC());
        assertThat(ProviderSafetyCheck.beanViolations(Map.of("ok", genuineFake))).isEmpty();
        assertThat(genuineFake).isInstanceOf(FakeProvider.class);

        List<String> violations = ProviderSafetyCheck.beanViolations(Map.of("realPayment", notFake));
        assertThat(violations).hasSize(1);
        assertThat(violations.getFirst()).contains("realPayment");
    }
}
