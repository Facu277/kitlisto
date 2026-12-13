package com.kitlisto;

import com.kitlisto.providers.EmailSender;
import com.kitlisto.providers.FakeProvider;
import com.kitlisto.providers.PaymentProvider;
import com.kitlisto.providers.safety.ProviderSafetyCheck;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.annotation.Configuration;

import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLConnection;
import java.nio.channels.SocketChannel;
import java.util.stream.Stream;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Reglas estaticas adicionales sobre los puertos de proveedores (criterios 1a-3, 1a-8 y caso 15):
 * lo unico que puede implementar un puerto es un Fake*, el modulo providers solo expone interfaces
 * y no hay clientes de red de bajo nivel. Cada regla tiene un control negativo para no ser vacua.
 */
class ProviderIsolationRulesTest {

    private static JavaClasses production;

    @BeforeAll
    static void importProductionClasses() {
        production = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.kitlisto");
    }

    static Stream<Class<?>> ports() {
        return ProviderSafetyCheck.PROVIDER_PORTS.stream();
    }

    private static ArchRule onlyFakesImplement(Class<?> port) {
        return classes().that().implement(port).and().areNotInterfaces()
                .should().implement(FakeProvider.class)
                .andShould().haveSimpleNameStartingWith("Fake")
                .andShould().resideInAPackage("com.kitlisto.providers.fake")
                .because("en local/test/demo solo puede existir una implementacion fake de " + port.getSimpleName());
    }

    private static ArchRule onlyInterfacesIn(String packageName) {
        return classes()
                .that().resideInAPackage(packageName).and().areTopLevelClasses()
                .should().beInterfaces()
                .because("la API publica del modulo providers son solo puertos; las implementaciones son internas");
    }

    static final ArchRule PROVIDERS_PUBLIC_API_IS_ONLY_INTERFACES = onlyInterfacesIn("com.kitlisto.providers");

    static final ArchRule PROVIDERS_INTERNALS_ARE_NOT_USED_FROM_OTHER_MODULES = noClasses()
            .that().resideOutsideOfPackage("com.kitlisto.providers..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.kitlisto.providers.fake..", "com.kitlisto.providers.safety..", "com.kitlisto.providers.time..")
            .because("los demas modulos dependen solo de los puertos");

    static final ArchRule EVERY_FAKE_CLASS_IS_MARKED_AS_FAKE = classes()
            .that().resideInAPackage("com.kitlisto.providers.fake")
            .and().areNotInterfaces()
            .and(not(annotatedWith(Configuration.class)))
            .and().areTopLevelClasses()
            .should().implement(FakeProvider.class)
            .because("todo lo que vive en providers.fake debe ser reconocible por ProviderSafetyGuard");

    static final ArchRule NO_LOW_LEVEL_NETWORK_CLIENTS = noClasses()
            .that().resideInAPackage("com.kitlisto..")
            .should().dependOnClassesThat(belongToAnyOf(Socket.class, ServerSocket.class, SocketChannel.class,
                    URL.class, URLConnection.class, HttpURLConnection.class, ProcessBuilder.class))
            .orShould().dependOnClassesThat().resideInAnyPackage(
                    "javax.net..", "org.apache.hc..", "org.apache.http..", "okhttp3..", "javax.mail..",
                    "org.springframework.mail..", "org.springframework.http.client..",
                    "org.springframework.cloud.openfeign..", "org.springframework.ws.client..")
            .because("sin sockets, URLConnection, procesos externos ni clientes HTTP/SMTP en local/test/demo");

    @Test
    void productionCodeWasImported() {
        assertThat(production.contain("com.kitlisto.providers.fake.FakeEmailSender")).isTrue();
        assertThat(production.contain("com.kitlisto.providers.safety.ProviderSafetyGuard")).isTrue();
    }

    @ParameterizedTest
    @MethodSource("ports")
    void onlyFakeClassesImplementEachPort(Class<?> port) {
        onlyFakesImplement(port).check(production);
    }

    @ParameterizedTest
    @MethodSource("ports")
    void eachPortHasExactlyOneProductionImplementation(Class<?> port) {
        long implementations = production.stream()
                .filter(c -> !c.isInterface() && c.isAssignableTo(port))
                .count();

        assertThat(implementations).as(port.getSimpleName()).isEqualTo(1);
    }

    @Test
    void providersPublicApiIsOnlyInterfaces() {
        PROVIDERS_PUBLIC_API_IS_ONLY_INTERFACES.check(production);
    }

    @Test
    void providersInternalsAreNotUsedFromOutsideTheModule() {
        PROVIDERS_INTERNALS_ARE_NOT_USED_FROM_OTHER_MODULES.check(production);
    }

    @Test
    void everyClassInFakePackageIsAFakeProvider() {
        EVERY_FAKE_CLASS_IS_MARKED_AS_FAKE.check(production);
    }

    @Test
    void noLowLevelNetworkClients() {
        NO_LOW_LEVEL_NETWORK_CLIENTS.check(production);
    }

    // --- Controles negativos: las reglas detectan violaciones reales ---

    @Test
    void portRuleDetectsARealLookingImplementation() {
        JavaClasses violating = new ClassFileImporter().importClasses(RealLookingPayment.class);

        assertThatThrownBy(() -> onlyFakesImplement(PaymentProvider.class).check(violating))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("RealLookingPayment");
    }

    @Test
    void portRuleAlsoDetectsAFakeNamedClassOutsideTheFakePackage() {
        JavaClasses violating = new ClassFileImporter().importClasses(FakeNamedButMisplacedEmail.class);

        assertThatThrownBy(() -> onlyFakesImplement(EmailSender.class).check(violating))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("FakeNamedButMisplacedEmail");
    }

    @Test
    void networkRuleDetectsRawSocketUsage() {
        JavaClasses violating = new ClassFileImporter().importClasses(UsesRawSocket.class);

        assertThatThrownBy(() -> NO_LOW_LEVEL_NETWORK_CLIENTS.check(violating))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("java.net.Socket");
    }

    @Test
    void networkRuleDetectsUrlOpenConnection() {
        JavaClasses violating = new ClassFileImporter().importClasses(UsesUrlConnection.class);

        assertThatThrownBy(() -> NO_LOW_LEVEL_NETWORK_CLIENTS.check(violating))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("java.net.URL");
    }

    @Test
    void internalsRuleDetectsOutsideUsage() {
        JavaClasses violating = new ClassFileImporter().importClasses(
                UsesSafetyInternals.class, com.kitlisto.providers.safety.ProviderSafetyCheck.class);

        assertThatThrownBy(() -> PROVIDERS_INTERNALS_ARE_NOT_USED_FROM_OTHER_MODULES.check(violating))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("UsesSafetyInternals");
    }

    @Test
    void publicApiRuleDetectsAConcreteClassInTheCheckedPackage() {
        // Esta propia clase de prueba es concreta y vive en com.kitlisto: la misma regla, aplicada ahi, debe fallar.
        JavaClasses violating = new ClassFileImporter().importClasses(ProviderIsolationRulesTest.class);

        assertThatThrownBy(() -> onlyInterfacesIn("com.kitlisto").check(violating))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("ProviderIsolationRulesTest");
    }

    // --- Fixtures: nunca se ejecutan, solo se analizan por bytecode ---

    @SuppressWarnings("unused")
    static class RealLookingPayment implements PaymentProvider {
        @Override
        public Result charge(Request request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Result refund(String paymentReference) {
            throw new UnsupportedOperationException();
        }
    }

    @SuppressWarnings("unused")
    static class FakeNamedButMisplacedEmail implements EmailSender, FakeProvider {
        @Override
        public void send(Notification notification) {
        }
    }

    @SuppressWarnings("unused")
    static class UsesRawSocket {
        Object connect() throws Exception {
            return new Socket("127.0.0.1", 1);
        }
    }

    @SuppressWarnings("unused")
    static class UsesUrlConnection {
        Object open() throws Exception {
            return new URL("http://localhost/").openConnection();
        }
    }

    @SuppressWarnings("unused")
    static class UsesSafetyInternals {
        Object use() {
            return com.kitlisto.providers.safety.ProviderSafetyCheck.PROVIDER_PORTS;
        }
    }
}
