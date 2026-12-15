package com.kitlisto.providers.safety;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Excepción acotada a la barrera de base de datos para la demo desplegada en Neon: solo con el host nombrado de forma
 * explícita, solo perfil demo, solo *.neon.tech, como único host y con TLS obligatorio. Sin la propiedad, todo sigue
 * restringido a localhost/postgres.
 */
class ProviderSafetyManagedDatabaseTest {

    private static final String NEON = "ep-sintetico-123456.us-east-2.aws.neon.tech";
    private static final String NEON_URL =
            "jdbc:postgresql://" + NEON + ":5432/kitlisto?logServerErrorDetail=false&sslmode=require";

    private static MockEnvironment demo(String managedHost, String url) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("demo");
        if (managedHost != null) {
            env.setProperty(ProviderSafetyCheck.MANAGED_DB_HOST_PROPERTY, managedHost);
        }
        env.setProperty("spring.datasource.url", url);
        return env;
    }

    @Test
    void demoWithTheDeclaredNeonHostAndTlsPasses() {
        assertThat(ProviderSafetyCheck.environmentViolations(demo(NEON, NEON_URL))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"require", "verify-ca", "verify-full", "REQUIRE"})
    void strongSslModesAreAccepted(String mode) {
        String url = "jdbc:postgresql://" + NEON + "/kitlisto?sslmode=" + mode;
        assertThat(ProviderSafetyCheck.environmentViolations(demo(NEON, url))).isEmpty();
    }

    @Test
    void theHostComparisonIgnoresCaseAndSurroundingSpaces() {
        assertThat(ProviderSafetyCheck.environmentViolations(demo("  " + NEON.toUpperCase() + " ", NEON_URL))).isEmpty();
    }

    @Test
    void withoutTheDeclaredHostNeonIsStillRejected() {
        List<String> violations = ProviderSafetyCheck.environmentViolations(demo(null, NEON_URL));
        assertThat(violations).singleElement().asString().contains("spring.datasource.url");
    }

    @Test
    void aBlankDeclaredHostKeepsTheDefaultRestriction() {
        assertThat(ProviderSafetyCheck.environmentViolations(demo("   ", NEON_URL))).hasSize(1);
        assertThat(ProviderSafetyCheck.environmentViolations(
                demo("", "jdbc:postgresql://localhost:5434/kitlisto"))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "test"})
    void theExceptionIsRefusedOutsideDemo(String profile) {
        MockEnvironment env = demo(NEON, NEON_URL);
        env.setActiveProfiles(profile);
        List<String> violations = ProviderSafetyCheck.environmentViolations(env);
        assertThat(violations).anySatisfy(v -> assertThat(v).contains(ProviderSafetyCheck.MANAGED_DB_HOST_PROPERTY)
                .contains("demo"));
        assertThat(violations).anySatisfy(v -> assertThat(v).contains("spring.datasource.url"));
    }

    @Test
    void theExceptionIsRefusedWhenDemoIsCombinedWithAnotherProfile() {
        MockEnvironment env = demo(NEON, NEON_URL);
        env.setActiveProfiles("demo", "local");
        assertThat(ProviderSafetyCheck.environmentViolations(env))
                .anySatisfy(v -> assertThat(v).contains(ProviderSafetyCheck.MANAGED_DB_HOST_PROPERTY));
    }

    @Test
    void theExceptionIsRefusedWhenDemoIsOnlyTheDefaultProfileAlongsideOthers() {
        MockEnvironment env = new MockEnvironment();
        env.setDefaultProfiles("demo", "test");
        env.setProperty(ProviderSafetyCheck.MANAGED_DB_HOST_PROPERTY, NEON);
        env.setProperty("spring.datasource.url", NEON_URL);
        assertThat(ProviderSafetyCheck.environmentViolations(env)).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "db.example.com",
            "neon.tech",
            "ep-x.neon.tech.example.com",
            "ep-x.neon-tech.com",
            "ep_x.neon.tech",
            "-ep.neon.tech",
            "ep-x..neon.tech",
            "*.neon.tech",
            "ep-x.neon.tech:5432",
            "ep-x.neon.tech/kitlisto",
            "10.0.0.5"})
    void onlyNeonHostnamesCanBeDeclared(String host) {
        String url = "jdbc:postgresql://" + host + "/kitlisto?sslmode=require";
        List<String> violations = ProviderSafetyCheck.environmentViolations(demo(host, url));
        assertThat(violations).anySatisfy(v -> assertThat(v).contains("*.neon.tech"));
        assertThat(violations).anySatisfy(v -> assertThat(v).contains("spring.datasource.url"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "?logServerErrorDetail=false",
            "?sslmode=prefer",
            "?sslmode=disable",
            "?sslmode=allow",
            "?sslmode=",
            "?sslmode=require&sslmode=disable",
            "?sslmode=disable&sslmode=require",
            "?sslmode=require&ssl=false",
            "?SSLMODE=require&sslMode=prefer",
            "?ssl=true"})
    void theManagedHostRequiresTls(String query) {
        String url = "jdbc:postgresql://" + NEON + ":5432/kitlisto" + query;
        assertThat(ProviderSafetyCheck.environmentViolations(demo(NEON, url))).as(url).hasSize(1);
    }

    @Test
    void percentEncodedSslModeIsDecodedBeforeChecking() {
        String weak = "jdbc:postgresql://" + NEON + "/kitlisto?ssl%6Dode=disable&sslmode=require";
        assertThat(ProviderSafetyCheck.environmentViolations(demo(NEON, weak))).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:postgresql://" + NEON + ",db.example.com/kitlisto?sslmode=require",
            "jdbc:postgresql://" + NEON + ",localhost/kitlisto?sslmode=require",
            "jdbc:postgresql://localhost," + NEON + "/kitlisto?sslmode=require",
            "jdbc:postgresql://" + NEON + "/kitlisto?sslmode=require&host=db.example.com",
            "jdbc:postgresql://ep-otro-999.us-east-2.aws.neon.tech/kitlisto?sslmode=require",
            "jdbc:postgresql://user@" + NEON + "/kitlisto?sslmode=require"})
    void onlyTheDeclaredHostAloneIsAllowed(String url) {
        assertThat(ProviderSafetyCheck.environmentViolations(demo(NEON, url))).as(url).hasSize(1);
    }

    @Test
    void flywayUrlIsCheckedWithTheSameRules() {
        MockEnvironment env = demo(NEON, NEON_URL);
        env.setProperty("spring.flyway.url", "jdbc:postgresql://" + NEON + "/kitlisto?sslmode=disable");
        assertThat(ProviderSafetyCheck.environmentViolations(env))
                .singleElement().asString().contains("spring.flyway.url");
    }

    @Test
    void localDatabasesKeepWorkingInDemoWhenAManagedHostIsDeclared() {
        assertThat(ProviderSafetyCheck.environmentViolations(
                demo(NEON, "jdbc:postgresql://postgres:5432/kitlisto"))).isEmpty();
    }

    @Test
    void violationMessagesNeverEchoTheDeclaredValue() {
        String hostile = "secreto-sintetico-9f3a.example.com";
        List<String> violations = ProviderSafetyCheck.environmentViolations(
                demo(hostile, "jdbc:postgresql://" + hostile + "/kitlisto?sslmode=require"));
        assertThat(violations).isNotEmpty().noneMatch(v -> v.contains("secreto-sintetico"));
    }
}
