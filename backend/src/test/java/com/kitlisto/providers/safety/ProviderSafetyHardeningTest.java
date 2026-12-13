package com.kitlisto.providers.safety;

import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.PaymentProvider;
import com.kitlisto.providers.fake.FakePaymentProvider;
import com.kitlisto.providers.fake.FakeProvidersConfiguration;
import com.kitlisto.providers.time.ClockConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.mock.env.MockEnvironment;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Correcciones post-revision del guard: nombres relajados de Spring, saneo de mensajes, hosts de base de datos,
 * logging.config y verificacion de la clase real del bean.
 */
class ProviderSafetyHardeningTest {

    private static final String SECRET = "valor-secreto-sintetico-b0b0";

    private static MockEnvironment testEnvironment() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("test");
        return env;
    }

    private static String joined(List<String> violations) {
        return String.join("|", violations);
    }

    // ---------------------------------------------------------------- 1) nombres relajados de Spring

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "spring.ma-il.host|spring.mail.host",
            "spring.mail[host]|spring.mail.host",
            "kitlisto.provi-ders.mode|kitlisto.providers.mode",
            "kitlisto.providers[mode]|kitlisto.providers.mode",
    })
    void theSpringBinderReadsTheRelaxedVariantsSoTheGuardMustToo(String relaxed, String canonical) {
        MockEnvironment env = testEnvironment();
        env.setProperty(relaxed, "real");

        // Documenta la amenaza: el binder lee la variante relajada como si fuera la propiedad canonica...
        ConfigurableEnvironment configurable = env;
        ConfigurationPropertySources.attach(configurable);
        assertThat(Binder.get(configurable).bind(canonical, String.class).orElse(null))
                .as("el binder de Spring debe resolver %s como %s", relaxed, canonical).isEqualTo("real");

        // ...y el guard la bloquea.
        assertThat(ProviderSafetyCheck.environmentViolations(env)).as(relaxed).isNotEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "spring.ma-il.host",
            "spring.mail[host]",
            "spring.mail.properties[mail.smtp.host]",
            "Spring.Mail.Host",
            "SPRING_MAIL_HOST",
            "spring_mail_host",
            "spring.m-a-i-l.host",
    })
    void relaxedMailHostVariantsAreViolationsWithoutLeakingTheValue(String property) {
        MockEnvironment env = testEnvironment();
        env.setProperty(property, SECRET);

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).as(property).hasSize(1);
        assertThat(violations.getFirst()).contains(property);
        assertThat(joined(violations)).doesNotContain(SECRET);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "kitlisto.provi-ders.mode",
            "kitlisto.providers[mode]",
            "KITLISTO_PROVIDERS_MODE",
            "Kitlisto.Providers.Mode",
            "kitlisto.providers.mo-de",
    })
    void relaxedProvidersModeVariantsAreViolationsWhenNotFake(String property) {
        MockEnvironment env = testEnvironment();
        env.setProperty(property, "real");

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).as(property).hasSize(1);
        assertThat(joined(violations)).doesNotContain("real");

        MockEnvironment fake = testEnvironment();
        fake.setProperty(property, "fake");
        assertThat(ProviderSafetyCheck.environmentViolations(fake)).as(property + "=fake").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"kitlisto.provi-ders.payment.api-key", "kitlisto.providers[payment][api-key]",
            "KITLISTO_PROVIDERS_EMAIL_HOST"})
    void relaxedProvidersSubtreeVariantsAreViolations(String property) {
        MockEnvironment env = testEnvironment();
        env.setProperty(property, SECRET);

        assertThat(ProviderSafetyCheck.environmentViolations(env)).as(property).hasSize(1);
    }

    static Stream<String> forbiddenPrefixes() {
        return ProviderSafetyCheck.FORBIDDEN_PREFIXES.stream();
    }

    /** Todas las familias (email, pagos, mensajeria, nube) en tres grafias relajadas distintas. */
    @ParameterizedTest
    @MethodSource("forbiddenPrefixes")
    void everyForbiddenFamilyIsBlockedInRelaxedSpellings(String prefix) {
        String dotted = prefix.toLowerCase().replace('_', '.');
        String base = dotted.endsWith(".") ? dotted : dotted + ".";
        List<String> spellings = List.of(
                dashed(base) + "clave",                                  // guion en medio de una palabra
                base.substring(0, base.length() - 1) + "[clave]",        // notacion con corchetes
                Character.toUpperCase(base.charAt(0)) + base.substring(1) + "Clave", // mayusculas mezcladas
                base.toUpperCase().replace('.', '_') + "CLAVE");         // estilo variable de entorno
        for (String property : spellings) {
            MockEnvironment env = testEnvironment();
            env.setProperty(property, SECRET);

            List<String> violations = ProviderSafetyCheck.environmentViolations(env);

            assertThat(violations).as(property).hasSize(1);
            assertThat(joined(violations)).as(property).doesNotContain(SECRET);
        }
    }

    private static String dashed(String text) {
        return text.length() > 2 ? text.substring(0, 2) + "-" + text.substring(2) : text;
    }

    @Test
    void unrelatedNamesThatMerelyContainForbiddenWordsInTheMiddleAreNotViolations() {
        MockEnvironment env = testEnvironment();
        env.setProperty("management.endpoint.health.show-details", "never");
        env.setProperty("spring.application.name", "kitlisto");
        env.setProperty("my.smtp.note", "x");

        assertThat(ProviderSafetyCheck.environmentViolations(env)).isEmpty();
    }

    // ---------------------------------------------------------------- 2) saneo de mensajes

    @Test
    void controlCharactersAreRemovedFromPropertyNamesInViolations() {
        MockEnvironment env = testEnvironment();
        env.setProperty("SMTP_HOST\n[ERROR] fake log line\r\u0007\u202E", SECRET);

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).hasSize(1);
        assertThat(violations.getFirst()).doesNotContain("\n", "\r", "\u0007", "\u202E").contains("SMTP_HOST");
        assertThat(joined(violations)).doesNotContain(SECRET);
    }

    @Test
    void veryLongPropertyNamesAreTruncated() {
        MockEnvironment env = testEnvironment();
        String longName = "SMTP_HOST_" + "x".repeat(5000);
        env.setProperty(longName, SECRET);

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).hasSize(1);
        assertThat(violations.getFirst()).doesNotContain(longName).hasSizeLessThan(250);
    }

    @Test
    void profileNamesAreSanitizedInViolations() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod\nINFO forged entry", "q".repeat(500));

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).hasSize(2);
        assertThat(joined(violations)).doesNotContain("\n");
        assertThat(violations).allSatisfy(v -> assertThat(v).hasSizeLessThan(250));
    }

    @Test
    void beanViolationsSanitizeBeanNamesToo() {
        PaymentProvider realLooking = realLookingPayment();

        List<String> violations = ProviderSafetyCheck.beanViolations(Map.of("bean\nforjado" + "z".repeat(400), realLooking));

        assertThat(violations).hasSize(1);
        assertThat(violations.getFirst()).doesNotContain("\n").hasSizeLessThan(400);
    }

    @Test
    void theExceptionAlsoSanitizesWhateverTextItIsGiven() {
        UnsafeProviderConfigurationException failure = new UnsafeProviderConfigurationException(
                List.of("linea\nforjada\u0007" + "y".repeat(2000)));

        assertThat(failure.getMessage()).doesNotContain("\n", "\u0007").hasSizeLessThan(600);
        assertThat(failure.violations().getFirst()).doesNotContain("\n", "\u0007");
    }

    // ---------------------------------------------------------------- 3) hosts de BD y logging.config

    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:postgresql://localhost:5434/kitlisto",
            "jdbc:postgresql://localhost/kitlisto",
            "jdbc:postgresql://127.0.0.1:55432/test?loggerLevel=OFF",
            "jdbc:postgresql://[::1]:5432/kitlisto",
            "jdbc:postgresql://postgres:5432/kitlisto",
            "jdbc:postgresql://LOCALHOST:5432/kitlisto",
            "jdbc:postgresql://localhost:5432,127.0.0.1:5433/kitlisto",
    })
    void localDatabaseUrlsAreAllowed(String url) {
        MockEnvironment env = testEnvironment();
        env.setProperty("spring.datasource.url", url);

        assertThat(ProviderSafetyCheck.environmentViolations(env)).as(url).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:postgresql://db.prod.example:5432/kitlisto",
            "jdbc:postgresql://10.0.0.5:5432/kitlisto",
            "jdbc:postgresql://localhost.evil.example/kitlisto",
            "jdbc:postgresql://localhost@evil.example/kitlisto",
            "jdbc:postgresql://user:clave@localhost/kitlisto",
            "jdbc:postgresql://localhost,evil.example/kitlisto",
            "jdbc:postgresql://localhost:5432/kitlisto?PGHOST=evil.example",
            "jdbc:postgresql://localhost:5432/kitlisto?pghost=evil.example",
            "jdbc:postgresql://localhost:5432/kitlisto?host=evil.example",
            "jdbc:postgresql:///kitlisto",
            "jdbc:postgresql://localhost:abc/kitlisto",
            "jdbc:postgresql://localhost:5432/kitlisto#x",
            "jdbc:mysql://localhost:3306/kitlisto",
            "jdbc:h2:mem:kitlisto",
            "postgresql://localhost/kitlisto",
            "https://localhost/kitlisto",
            "${NO_EXISTE_EN_NINGUN_LADO}",
    })
    void remoteOrAmbiguousDatabaseUrlsAreViolationsWithoutLeakingTheValue(String url) {
        MockEnvironment env = testEnvironment();
        env.setProperty("spring.datasource.url", url);

        List<String> violations = ProviderSafetyCheck.environmentViolations(env);

        assertThat(violations).as(url).hasSize(1);
        assertThat(violations.getFirst()).contains("spring.datasource.url");
        assertThat(joined(violations)).doesNotContain("evil.example").doesNotContain("db.prod").doesNotContain("clave");
    }

    @ParameterizedTest
    @ValueSource(strings = {"spring.datasource.url", "SPRING_DATASOURCE_URL", "spring.data-source.url",
            "spring.datasource[url]", "spring.flyway.url", "spring.datasource.hikari.jdbc-url"})
    void everySpellingOfTheDatabaseUrlIsChecked(String property) {
        MockEnvironment env = testEnvironment();
        env.setProperty(property, "jdbc:postgresql://db.prod.example:5432/kitlisto");

        assertThat(ProviderSafetyCheck.environmentViolations(env)).as(property).hasSize(1);
    }

    @Test
    void blankDatabaseUrlAndAbsentUrlAreNotViolations() {
        MockEnvironment env = testEnvironment();
        env.setProperty("spring.datasource.url", "  ");

        assertThat(ProviderSafetyCheck.environmentViolations(env)).isEmpty();
        assertThat(ProviderSafetyCheck.environmentViolations(testEnvironment())).isEmpty();
    }

    @Test
    void databaseUrlBuiltFromPlaceholdersIsCheckedAfterResolution() {
        MockEnvironment env = testEnvironment();
        env.setProperty("spring.datasource.url",
                "jdbc:postgresql://${KITLISTO_DB_HOST:localhost}:${KITLISTO_DB_PORT:5434}/kitlisto");
        assertThat(ProviderSafetyCheck.environmentViolations(env)).isEmpty();

        env.setProperty("KITLISTO_DB_HOST", "db.prod.example");
        assertThat(ProviderSafetyCheck.environmentViolations(env)).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"classpath:logback-spring.xml", "CLASSPATH:logback.xml", " classpath:x.xml"})
    void classpathLoggingConfigIsAllowed(String location) {
        MockEnvironment env = testEnvironment();
        env.setProperty("logging.config", location);

        assertThat(ProviderSafetyCheck.environmentViolations(env)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"file:/etc/logback.xml", "http://evil.example/logback.xml", "https://evil.example/l.xml",
            "/etc/logback.xml", "C:\\logback.xml", "\\\\servidor\\share\\logback.xml", "logback.xml", "jar:file:/x.jar!/l.xml"})
    void nonClasspathLoggingConfigIsAViolation(String location) {
        for (String property : List.of("logging.config", "LOGGING_CONFIG", "logging[config]")) {
            MockEnvironment env = testEnvironment();
            env.setProperty(property, location);

            List<String> violations = ProviderSafetyCheck.environmentViolations(env);

            assertThat(violations).as(property + "=" + location).hasSize(1);
            assertThat(joined(violations)).doesNotContain("evil.example");
        }
    }

    // ---------------------------------------------------------------- 4) clase real del bean

    private static PaymentProvider realLookingPayment() {
        return new PaymentProvider() {
            @Override
            public Result charge(Request request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Result refund(String paymentReference) {
                throw new UnsupportedOperationException();
            }
        };
    }

    /** Declara FakeProvider pero vive fuera de providers.fake: no debe pasar. */
    static class ImpostorPaymentProvider implements PaymentProvider, FakeProvider {
        @Override
        public Result charge(Request request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Result refund(String paymentReference) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    void aClassImplementingFakeProviderOutsideTheFakePackageIsRejected() {
        List<String> violations = ProviderSafetyCheck.beanViolations(Map.of("impostor", new ImpostorPaymentProvider()));

        assertThat(violations).hasSize(1);
        assertThat(violations.getFirst()).contains("impostor").contains("com.kitlisto.providers.fake");
    }

    @Test
    void aSubclassOfAFakeOutsideTheFakePackageIsRejected() {
        class SubclassOfFake extends FakePaymentProvider {
            SubclassOfFake() {
                super(Clock.systemUTC());
            }
        }

        assertThat(ProviderSafetyCheck.beanViolations(Map.of("sub", new SubclassOfFake()))).hasSize(1);
    }

    @Test
    void aCglibProxyOfAGenuineFakeIsAccepted() {
        ProxyFactory factory = new ProxyFactory(new FakePaymentProvider(Clock.systemUTC()));
        factory.setProxyTargetClass(true);
        Object proxy = factory.getProxy();

        assertThat(proxy).isInstanceOf(FakeProvider.class);
        assertThat(ProviderSafetyCheck.beanViolations(Map.of("proxied", proxy))).isEmpty();
    }

    @Test
    void aProxyAroundAnImpostorIsRejectedEvenThoughTheProxyIsAFakeProvider() {
        ProxyFactory factory = new ProxyFactory(new ImpostorPaymentProvider());
        Object proxy = factory.getProxy();

        assertThat(proxy).isInstanceOf(FakeProvider.class);
        assertThat(ProviderSafetyCheck.beanViolations(Map.of("proxiedImpostor", proxy))).hasSize(1);
    }

    @Test
    void theGuardFailsTheContextWhenAnImpostorFakeIsRegistered() {
        new ApplicationContextRunner()
                .withInitializer(context -> {
                    context.getEnvironment().getPropertySources().remove("systemProperties");
                    context.getEnvironment().getPropertySources().remove("systemEnvironment");
                    context.getEnvironment().setActiveProfiles("test");
                })
                .withUserConfiguration(FakeProvidersConfiguration.class, ClockConfiguration.class,
                        ProviderSafetyGuard.class)
                .withBean("impostor", ImpostorPaymentProvider.class)
                .run(context -> {
                    assertThat(context).hasFailed();
                    Throwable cause = context.getStartupFailure();
                    while (cause != null && !(cause instanceof UnsafeProviderConfigurationException)) {
                        cause = cause.getCause();
                    }
                    assertThat(cause).isInstanceOf(UnsafeProviderConfigurationException.class);
                    assertThat(((UnsafeProviderConfigurationException) cause).violations())
                            .anyMatch(v -> v.contains("impostor"));
                });
    }
}
