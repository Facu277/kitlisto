package com.kitlisto.providers.safety;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Cobertura sistematica del criterio 4 (arranque falla con credenciales/proveedores reales, sin filtrar valores):
 * cada prefijo prohibido, cada forma de origen de la propiedad y los casos limite del escaneo.
 */
class ProviderSafetyCoverageTest {

    private static final String SECRET = "valor-secreto-sintetico-c0ffee";

    private static MockEnvironment testEnvironment() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("test");
        return env;
    }

    static Stream<String> forbiddenPrefixes() {
        return ProviderSafetyCheck.FORBIDDEN_PREFIXES.stream();
    }

    @ParameterizedTest
    @MethodSource("forbiddenPrefixes")
    void everyForbiddenPrefixInEnvVarStyleIsAViolationWithoutLeakingTheValue(String prefix) {
        String property = prefix + "CLAVE";
        MockEnvironment env = testEnvironment();
        env.setProperty(property, SECRET);

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).as(property).hasSize(1);
        assertThat(violations.getFirst()).contains(property);
        assertThat(String.join("|", violations)).doesNotContain(SECRET);
        assertThat(new UnsafeProviderConfigurationException(violations).getMessage()).doesNotContain(SECRET);
    }

    @ParameterizedTest
    @MethodSource("forbiddenPrefixes")
    void everyForbiddenPrefixInDottedLowerCaseStyleIsAViolation(String prefix) {
        String property = prefix.toLowerCase().replace('_', '.') + "clave";
        MockEnvironment env = testEnvironment();
        env.setProperty(property, SECRET);

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).as(property).hasSize(1);
        assertThat(String.join("|", violations)).doesNotContain(SECRET);
    }

    @Test
    void smtpHostFromTheOperatingSystemEnvironmentIsDetected() {
        MockEnvironment env = testEnvironment();
        env.getPropertySources().addLast(new SystemEnvironmentPropertySource("systemEnvironment",
                Map.of("SMTP_HOST", SECRET, "PATH", "/usr/bin")));

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).hasSize(1);
        assertThat(violations.getFirst()).contains("SMTP_HOST");
        assertThat(violations.getFirst()).doesNotContain(SECRET);
    }

    @Test
    void propertyInALowPriorityPropertySourceIsStillDetected() {
        MockEnvironment env = testEnvironment();
        env.getPropertySources().addLast(new MapPropertySource("applicationConfig", Map.of("spring.mail.host", SECRET)));

        assertThat(ProviderSafetyCheck.environmentViolations(env)).hasSize(1);
    }

    @Test
    void unresolvablePlaceholderOnAForbiddenPropertyCountsAsPresentAndDoesNotLeak() {
        MockEnvironment env = testEnvironment();
        env.setProperty("spring.mail.host", "${VARIABLE_QUE_NO_EXISTE_" + SECRET + "}");

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).hasSize(1);
        assertThat(String.join("|", violations)).doesNotContain(SECRET);
    }

    @Test
    void unresolvablePlaceholderOnAnUnrelatedPropertyIsNotAViolation() {
        MockEnvironment env = testEnvironment();
        env.setProperty("spring.application.name", "${NO_EXISTE_NUNCA}");

        assertThat(ProviderSafetyCheck.environmentViolations(env)).isEmpty();
    }

    @Test
    void sameForbiddenPropertyInTwoSourcesIsReportedOnceAndWithoutValues() {
        MockEnvironment env = testEnvironment();
        env.setProperty("SMTP_HOST", SECRET);
        env.getPropertySources().addLast(new MapPropertySource("otra", Map.of("SMTP_HOST", SECRET)));

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).hasSize(1);
        assertThat(String.join("|", violations)).doesNotContain(SECRET);
    }

    @Test
    void realModeViolationDoesNotRevealWhichRealProviderWasRequested() {
        MockEnvironment env = testEnvironment();
        env.setProperty("KITLISTO_PROVIDERS_MODE", "mercadopago-" + SECRET);

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).hasSize(1);
        assertThat(String.join("|", violations)).doesNotContain(SECRET).doesNotContain("mercadopago-");
    }

    @Test
    void exceptionStackTraceAndViolationListDoNotContainValues() {
        MockEnvironment env = testEnvironment();
        env.setProperty("SMTP_HOST", SECRET);
        env.setProperty("SPRING_MAIL_PASSWORD", SECRET);
        env.setProperty("kitlisto.providers.mode", SECRET);

        UnsafeProviderConfigurationException failure =
                new UnsafeProviderConfigurationException(ProviderSafetyCheck.environmentViolations(env));

        java.io.StringWriter trace = new java.io.StringWriter();
        failure.printStackTrace(new java.io.PrintWriter(trace));
        assertThat(failure.violations()).hasSize(3);
        assertThat(trace.toString()).doesNotContain(SECRET);
        assertThat(failure.violations().toString()).doesNotContain(SECRET);
    }

    @Test
    void violationsListIsImmutable() {
        UnsafeProviderConfigurationException failure = new UnsafeProviderConfigurationException(List.of("a"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> failure.violations().add("b"))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
