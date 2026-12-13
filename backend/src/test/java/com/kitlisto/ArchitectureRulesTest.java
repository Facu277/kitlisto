package com.kitlisto;

import com.kitlisto.providers.fake.FakePaymentProvider;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Configuration;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Reglas de arquitectura sobre el código de producción (sin clases de prueba).
 * Garantizan que el MVP no puede abrir conexiones salientes ni usar SDKs de terceros.
 */
class ArchitectureRulesTest {

    private static final String[] FORBIDDEN_PACKAGES = {
            "java.net.http..",
            "org.springframework.web.client..",
            "org.springframework.web.reactive.function.client..",
            "jakarta.mail..",
            "com.stripe..",
            "com.mercadopago..",
            "software.amazon..",
            "com.amazonaws..",
            "com.twilio..",
            "com.sendgrid.."
    };

    static final ArchRule NO_OUTBOUND_CLIENTS_OR_EXTERNAL_SDKS = noClasses()
            .that().resideInAPackage("com.kitlisto..")
            .should().dependOnClassesThat().resideInAnyPackage(FORBIDDEN_PACKAGES)
            .because("local/test/demo no pueden usar clientes HTTP salientes ni SDKs de servicios externos");

    static final ArchRule FAKES_ARE_NOT_USED_DIRECTLY = noClasses()
            .that().resideOutsideOfPackage("com.kitlisto.providers.fake..")
            .and(areNotConfigurationClasses())
            .should().dependOnClassesThat().resideInAPackage("com.kitlisto.providers.fake..")
            .because("el resto del sistema debe depender de los puertos, no de las implementaciones fake");

    private static JavaClasses productionClasses;

    @BeforeAll
    static void importProductionClasses() {
        productionClasses = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.kitlisto");
    }

    @Test
    void productionCodeIsNotEmpty() {
        assertThat(productionClasses.contain("com.kitlisto.KitListoApplication")).isTrue();
        assertThat(productionClasses.contain("com.kitlisto.providers.fake.FakePaymentProvider")).isTrue();
        assertThat(productionClasses.stream().map(JavaClass::getName))
                .noneMatch(name -> name.endsWith("Test") || name.endsWith("Tests") || name.endsWith("IT"));
    }

    @Test
    void noOutboundHttpClientsOrExternalSdks() {
        NO_OUTBOUND_CLIENTS_OR_EXTERNAL_SDKS.check(productionClasses);
    }

    @Test
    void nothingOutsideFakePackageDependsOnFakeImplementations() {
        FAKES_ARE_NOT_USED_DIRECTLY.check(productionClasses);
    }

    // --- Las reglas no deben ser vacuas: se comprueba que detectan una violación real ---

    @Test
    void outboundRuleDetectsHttpClientUsage() {
        JavaClasses violating = new ClassFileImporter().importClasses(UsesJdkHttpClient.class);
        assertThatThrownBy(() -> NO_OUTBOUND_CLIENTS_OR_EXTERNAL_SDKS.check(violating))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("java.net.http");
    }

    @Test
    void fakeRuleDetectsDirectDependencyOnFakeImplementation() {
        JavaClasses violating = new ClassFileImporter().importClasses(UsesFakeDirectly.class, FakePaymentProvider.class);
        assertThatThrownBy(() -> FAKES_ARE_NOT_USED_DIRECTLY.check(violating))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("UsesFakeDirectly");
    }

    private static DescribedPredicate<JavaClass> areNotConfigurationClasses() {
        return DescribedPredicate.not(
                com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith(Configuration.class)
                        .as("are @Configuration classes"));
    }

    /** Fixtures de prueba: nunca se ejecutan, solo se analizan por bytecode. */
    @SuppressWarnings("unused")
    static class UsesJdkHttpClient {
        Object build() {
            return java.net.http.HttpClient.newHttpClient();
        }
    }

    @SuppressWarnings("unused")
    static class UsesFakeDirectly {
        Object build() {
            return new FakePaymentProvider(java.time.Clock.systemUTC());
        }
    }
}
