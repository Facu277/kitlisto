package com.kitlisto;

import com.kitlisto.tenancy.MarketplaceTransactional;
import com.kitlisto.tenancy.RlsSession;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantTransactional;
import com.kitlisto.tenancy.PlatformTransactions;
import com.kitlisto.tenancy.ScopedTransactions;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Reglas de seguridad por arquitectura: cada endpoint declara su autorizacion, los servicios de tenant usan el
 * puente RLS y el acceso a la base de datos y al contexto de tenant queda confinado. Cada regla tiene un control
 * negativo (un fixture que la viola) para no ser vacua.
 */
class SecurityArchitectureRulesTest {

    /** Paquetes de infraestructura/plataforma: no son servicios de tenant. */
    private static final String[] NON_TENANT_MODULES = {
            "com.kitlisto.identity..", "com.kitlisto.tenancy..", "com.kitlisto.audit..", "com.kitlisto.demo..",
            "com.kitlisto.providers..", "com.kitlisto.shared.."};

    private static final DescribedPredicate<JavaClass> ARE_CONTROLLERS =
            DescribedPredicate.describe("controllers (@Controller / @RestController, directa o como meta-anotacion)",
                    c -> c.isAnnotatedWith(Controller.class) || c.isMetaAnnotatedWith(Controller.class));

    private static final DescribedPredicate<JavaMethod> ARE_REQUEST_HANDLERS =
            DescribedPredicate.describe("handler methods (@RequestMapping, directa o como meta-anotacion), de cualquier visibilidad",
                    m -> m.isAnnotatedWith(RequestMapping.class) || m.isMetaAnnotatedWith(RequestMapping.class));

    /** Casos de uso sin sesion (comprador invitado): abren sus transacciones con ScopedTransactions. */
    private static final DescribedPredicate<JavaClass> USE_SCOPED_TRANSACTIONS =
            DescribedPredicate.describe("use ScopedTransactions (casos de uso sin sesion)",
                    c -> c.getDirectDependenciesFromSelf().stream()
                            .anyMatch(d -> d.getTargetClass().isAssignableTo(ScopedTransactions.class)));

    private static final ArchCondition<JavaMethod> HAVE_PRE_AUTHORIZE =
            new ArchCondition<>("be annotated with @PreAuthorize (use permitAll() explicitly for public endpoints)") {
                @Override
                public void check(JavaMethod method, ConditionEvents events) {
                    if (!method.isAnnotatedWith(PreAuthorize.class)) {
                        events.add(SimpleConditionEvent.violated(method, method.getFullName() + " no tiene @PreAuthorize"));
                    }
                }
            };

    static final ArchRule EVERY_REQUEST_HANDLER_DECLARES_AUTHORIZATION = methods()
            .that(ARE_REQUEST_HANDLERS).and().areDeclaredInClassesThat(ARE_CONTROLLERS)
            .should(HAVE_PRE_AUTHORIZE)
            .because("deny-by-default: toda operacion HTTP declara su autorizacion (permitAll() solo en publicos explicitos)");

    static final ArchRule RLS_SESSION_IS_ONLY_USED_BY_TRUSTED_MODULES = noClasses()
            .that().resideOutsideOfPackages("com.kitlisto.tenancy..", "com.kitlisto.audit..", "com.kitlisto.demo..")
            .should().dependOnClassesThat().areAssignableTo(RlsSession.class)
            .because("fijar el tenant de RLS a mano solo corresponde al puente, a la auditoria y a la carga de datos demo");

    static final ArchRule CONTROLLERS_DO_NOT_ACCESS_THE_DATABASE = noClasses()
            .that(ARE_CONTROLLERS)
            .should().dependOnClassesThat().haveFullyQualifiedName(JdbcClient.class.getName())
            .orShould().dependOnClassesThat().haveFullyQualifiedName(JdbcTemplate.class.getName())
            .because("los controladores delegan en casos de uso transaccionales");

    static final ArchRule TENANT_SERVICES_ARE_TENANT_TRANSACTIONAL = classes()
            .that().areAnnotatedWith(Service.class).and().resideOutsideOfPackages(NON_TENANT_MODULES)
            .and().resideOutsideOfPackage("com.kitlisto.marketplace..")
            .and(DescribedPredicate.not(USE_SCOPED_TRANSACTIONS))
            .should().beAnnotatedWith(TenantTransactional.class)
            .because("todo servicio de un modulo de negocio opera dentro del puente RLS");

    static final ArchRule ONLY_ORDERS_OPEN_SCOPED_TRANSACTIONS = noClasses()
            .that().resideOutsideOfPackages("com.kitlisto.orders..", "com.kitlisto.tenancy..", "com.kitlisto.offers..",
                    "com.kitlisto.messaging..")
            .should().dependOnClassesThat().areAssignableTo(ScopedTransactions.class)
            .because("las transacciones de sistema (sin sesion) solo corresponden a pedidos de invitados, sus mensajes y "
                    + "su mantenimiento; offers solo consulta el tenant fijado");

    static final ArchRule ONLY_IDENTITY_OPENS_PLATFORM_TRANSACTIONS = noClasses()
            .that().resideOutsideOfPackages("com.kitlisto.identity.admin..", "com.kitlisto.identity.account..",
                    "com.kitlisto.tenancy..")
            .should().dependOnClassesThat().areAssignableTo(PlatformTransactions.class)
            .because("el modo admin de plataforma y el de invitacion solo corresponden a la administracion y a la "
                    + "activacion de cuentas");

    static final ArchRule MARKETPLACE_SERVICES_ARE_MARKETPLACE_TRANSACTIONAL = classes()
            .that().areAnnotatedWith(Service.class).and().resideInAPackage("com.kitlisto.marketplace..")
            .should().beAnnotatedWith(MarketplaceTransactional.class)
            .because("el portal publico lee solo en modo marketplace (solo lectura, sin tenant)");

    static final ArchRule ONLY_MARKETPLACE_USES_PUBLIC_READ_MODE = noClasses()
            .that().resideOutsideOfPackages("com.kitlisto.marketplace..", "com.kitlisto.tenancy..")
            .should().dependOnClassesThat().areAssignableTo(MarketplaceTransactional.class)
            .because("la lectura publica entre tenants solo corresponde al portal");

    static final ArchRule TENANT_SERVICES_DO_NOT_USE_PLAIN_TRANSACTIONAL = noClasses()
            .that().resideOutsideOfPackages(NON_TENANT_MODULES)
            .should().dependOnClassesThat().haveFullyQualifiedName(Transactional.class.getName())
            .because("@Transactional no fija app.tenant_id: los modulos de negocio usan @TenantTransactional");

    static final ArchRule ONLY_IDENTITY_SECURITY_BINDS_THE_TENANT_CONTEXT = noClasses()
            .that().resideOutsideOfPackage("com.kitlisto.identity.security..")
            .should().callMethod(TenantContextHolder.class, "set", TenantContext.class)
            .orShould().callMethod(TenantContextHolder.class, "clear")
            .because("el TenantContext solo lo publica y limpia el filtro de sesion (nadie lo fija a mano)");

    static final ArchRule JDBC_ONLY_IN_REPOSITORIES_OR_INFRASTRUCTURE_MODULES = noClasses()
            .that().resideOutsideOfPackages("com.kitlisto.tenancy..", "com.kitlisto.audit..", "com.kitlisto.identity..",
                    "com.kitlisto.demo..")
            .and().areNotAnnotatedWith(Repository.class)
            .should().dependOnClassesThat().haveFullyQualifiedName(JdbcClient.class.getName())
            .orShould().dependOnClassesThat().haveFullyQualifiedName(JdbcTemplate.class.getName())
            .because("el SQL vive en repositorios (o en los modulos de infraestructura), no en servicios ni controladores");

    private static JavaClasses production;

    @BeforeAll
    static void importProduction() {
        production = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.kitlisto");
    }

    private static JavaClasses fixtures(Class<?>... classes) {
        return new ClassFileImporter().importClasses(classes);
    }

    @Test
    void productionClassesAreActuallyScanned() {
        assertThat(production.contain("com.kitlisto.identity.auth.AuthController")).isTrue();
        assertThat(production.contain("com.kitlisto.catalog.web.ProductController")).isTrue();
        assertThat(production.contain("com.kitlisto.catalog.product.ProductService")).isTrue();
        long controllers = production.stream().filter(c -> c.isAnnotatedWith(RestController.class)).count();
        assertThat(controllers).isGreaterThanOrEqualTo(3);
        long handlers = production.stream().filter(c -> c.isAnnotatedWith(RestController.class))
                .flatMap(c -> c.getMethods().stream()).filter(ARE_REQUEST_HANDLERS::test).count();
        assertThat(handlers).isGreaterThan(5);
    }

    @Test
    void everyRequestHandlerHasPreAuthorize() {
        EVERY_REQUEST_HANDLER_DECLARES_AUTHORIZATION.check(production);
    }

    @Test
    void preAuthorizeRuleDetectsPublicPackagePrivateAndMetaAnnotatedHandlers() {
        for (Class<?> fixture : new Class<?>[]{UnprotectedPublicController.class, UnprotectedPackagePrivateController.class,
                UnprotectedPlainController.class, UnprotectedDirectRequestMappingController.class}) {
            assertThatThrownBy(() -> EVERY_REQUEST_HANDLER_DECLARES_AUTHORIZATION.check(fixtures(fixture)))
                    .as(fixture.getSimpleName()).isInstanceOf(AssertionError.class).hasMessageContaining("leak");
        }
    }

    @Test
    void rlsSessionIsOnlyUsedByTrustedModules() {
        RLS_SESSION_IS_ONLY_USED_BY_TRUSTED_MODULES.check(production);
        assertThatThrownBy(() -> RLS_SESSION_IS_ONLY_USED_BY_TRUSTED_MODULES.check(fixtures(MisusesRls.class)))
                .isInstanceOf(AssertionError.class).hasMessageContaining("MisusesRls");
    }

    @Test
    void controllersDoNotTouchTheDatabaseDirectly() {
        CONTROLLERS_DO_NOT_ACCESS_THE_DATABASE.check(production);
        assertThatThrownBy(() -> CONTROLLERS_DO_NOT_ACCESS_THE_DATABASE.check(fixtures(ControllerWithJdbc.class)))
                .isInstanceOf(AssertionError.class).hasMessageContaining("ControllerWithJdbc");
    }

    @Test
    void everyBusinessServiceIsTenantTransactional() {
        TENANT_SERVICES_ARE_TENANT_TRANSACTIONAL.check(production);
        assertThatThrownBy(() -> TENANT_SERVICES_ARE_TENANT_TRANSACTIONAL.check(fixtures(PlainBusinessService.class)))
                .isInstanceOf(AssertionError.class).hasMessageContaining("PlainBusinessService");
        // un servicio del modulo de identidad no esta obligado (no es de tenant)
        TENANT_SERVICES_ARE_TENANT_TRANSACTIONAL.check(production);
    }

    @Test
    void thePublicReadModeIsOnlyUsedByTheMarketplace() {
        MARKETPLACE_SERVICES_ARE_MARKETPLACE_TRANSACTIONAL.check(production);
        ONLY_MARKETPLACE_USES_PUBLIC_READ_MODE.check(production);
        assertThatThrownBy(() -> ONLY_MARKETPLACE_USES_PUBLIC_READ_MODE.check(fixtures(PublicReadOutsideMarketplace.class)))
                .isInstanceOf(AssertionError.class).hasMessageContaining("PublicReadOutsideMarketplace");
    }

    @Test
    void onlyOrdersOpenScopedTransactions() {
        ONLY_ORDERS_OPEN_SCOPED_TRANSACTIONS.check(production);
        assertThatThrownBy(() -> ONLY_ORDERS_OPEN_SCOPED_TRANSACTIONS.check(fixtures(ScopedOutsideOrders.class)))
                .isInstanceOf(AssertionError.class).hasMessageContaining("ScopedOutsideOrders");
        assertThat(production.contain("com.kitlisto.orders.GuestOrderService")).isTrue();
    }

    @Test
    void onlyAdministrationAndAccountsOpenPlatformTransactions() {
        ONLY_IDENTITY_OPENS_PLATFORM_TRANSACTIONS.check(production);
        assertThatThrownBy(() -> ONLY_IDENTITY_OPENS_PLATFORM_TRANSACTIONS.check(fixtures(PlatformOutsideIdentity.class)))
                .isInstanceOf(AssertionError.class).hasMessageContaining("PlatformOutsideIdentity");
        assertThat(production.contain("com.kitlisto.identity.admin.AdminService")).isTrue();
    }

    @Test
    void businessModulesNeverUsePlainTransactional() {
        TENANT_SERVICES_DO_NOT_USE_PLAIN_TRANSACTIONAL.check(production);
        assertThatThrownBy(() -> TENANT_SERVICES_DO_NOT_USE_PLAIN_TRANSACTIONAL.check(fixtures(UsesPlainTransactional.class)))
                .isInstanceOf(AssertionError.class).hasMessageContaining("UsesPlainTransactional");
    }

    @Test
    void onlyIdentitySecurityBindsTheTenantContext() {
        ONLY_IDENTITY_SECURITY_BINDS_THE_TENANT_CONTEXT.check(production);
        assertThatThrownBy(() -> ONLY_IDENTITY_SECURITY_BINDS_THE_TENANT_CONTEXT.check(fixtures(BindsTenantContext.class)))
                .isInstanceOf(AssertionError.class).hasMessageContaining("BindsTenantContext");
        assertThat(production.contain("com.kitlisto.identity.security.SessionGuardFilter")).isTrue();
    }

    @Test
    void jdbcAccessIsConfinedToRepositoriesAndInfrastructureModules() {
        JDBC_ONLY_IN_REPOSITORIES_OR_INFRASTRUCTURE_MODULES.check(production);
        assertThatThrownBy(() -> JDBC_ONLY_IN_REPOSITORIES_OR_INFRASTRUCTURE_MODULES.check(fixtures(ServiceWithJdbc.class)))
                .isInstanceOf(AssertionError.class).hasMessageContaining("ServiceWithJdbc");
        // un @Repository fuera de los modulos de infraestructura si puede usarlo
        JDBC_ONLY_IN_REPOSITORIES_OR_INFRASTRUCTURE_MODULES.check(fixtures(RepositoryWithJdbc.class, MisusesRls.class));
    }

    // --- Fixtures (solo se analizan por bytecode; viven en com.kitlisto, fuera de los modulos permitidos) ---

    @RestController
    static class UnprotectedPublicController {
        @org.springframework.web.bind.annotation.GetMapping("/leak")
        public String leak() {
            return "x";
        }
    }

    @RestController
    static class UnprotectedPackagePrivateController {
        @org.springframework.web.bind.annotation.PostMapping("/leak")
        String leak() {
            return "x";
        }
    }

    @Controller
    static class UnprotectedPlainController {
        @org.springframework.web.bind.annotation.DeleteMapping("/leak")
        protected void leak() {
        }
    }

    @RestController
    static class UnprotectedDirectRequestMappingController {
        @RequestMapping("/leak")
        private String leak() {
            return "x";
        }
    }

    @SuppressWarnings("unused")
    static class MisusesRls {
        void use(RlsSession rls) {
            rls.bindUser(java.util.UUID.randomUUID());
        }
    }

    @RestController
    @SuppressWarnings("unused")
    static class ControllerWithJdbc {
        private JdbcClient jdbc;
    }

    @Service
    @MarketplaceTransactional
    static class PublicReadOutsideMarketplace {
    }

    @SuppressWarnings("unused")
    static class PlatformOutsideIdentity {
        private PlatformTransactions platform;
    }

    @SuppressWarnings("unused")
    static class ScopedOutsideOrders {
        private ScopedTransactions scopes;
    }

    @Service
    @SuppressWarnings("unused")
    static class PlainBusinessService {
    }

    @SuppressWarnings("unused")
    static class UsesPlainTransactional {
        @Transactional
        void work() {
        }
    }

    @SuppressWarnings("unused")
    static class BindsTenantContext {
        void bind(TenantContext context) {
            TenantContextHolder.set(context);
            TenantContextHolder.clear();
        }
    }

    @Service
    @SuppressWarnings("unused")
    static class ServiceWithJdbc {
        private JdbcClient jdbc;
    }

    @Repository
    @SuppressWarnings("unused")
    static class RepositoryWithJdbc {
        private JdbcClient jdbc;
    }
}
