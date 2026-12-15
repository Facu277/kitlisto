package com.kitlisto;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica los limites del monolito modular: sin dependencias ciclicas ni accesos a internos de otros modulos, y que
 * las dependencias declaradas (allowedDependencies) coinciden con el grafo real.
 */
class ModularityTests {

    private final ApplicationModules modules = ApplicationModules.of(KitListoApplication.class);

    @Test
    void modulesRespectTheirBoundaries() {
        modules.verify();
    }

    @Test
    void providersIsADetectedModule() {
        assertThat(modules.getModuleByName("providers")).isPresent();
    }

    @Test
    void allFifteenModulesExist() {
        Set<String> names = modules.stream().map(m -> m.getIdentifier().toString()).collect(Collectors.toSet());
        assertThat(names).containsExactlyInAnyOrder("providers", "shared", "tenancy", "audit", "identity", "catalog",
                "academics", "schoollists", "stores", "mappings", "offers", "marketplace", "orders", "messaging", "demo");
    }

    @Test
    void dependencyGraphMatchesTheDeclaredOne() {
        assertThat(dependenciesOf("shared")).isEmpty();
        assertThat(dependenciesOf("tenancy")).isEmpty();
        assertThat(dependenciesOf("audit")).isSubsetOf("tenancy", "shared");
        // identity: administracion de plataforma (6a, invitacion por email) y moderacion de denuncias (6b, messaging).
        assertThat(dependenciesOf("identity")).isSubsetOf("tenancy", "audit", "shared", "providers", "messaging", "orders");
        assertThat(dependenciesOf("catalog")).isSubsetOf("tenancy", "audit", "shared");
        assertThat(dependenciesOf("academics")).isSubsetOf("tenancy", "audit", "shared");
        assertThat(dependenciesOf("stores")).isSubsetOf("tenancy", "audit", "shared");
        assertThat(dependenciesOf("schoollists")).isSubsetOf("tenancy", "audit", "shared", "academics");
        assertThat(dependenciesOf("mappings")).isSubsetOf("tenancy", "audit", "shared", "catalog", "schoollists");
        assertThat(dependenciesOf("offers")).isSubsetOf("tenancy", "audit", "shared", "catalog", "schoollists",
                "mappings", "stores");
        // marketplace: modelo de solo lectura por SQL; no depende de clases de otros modulos de negocio.
        assertThat(dependenciesOf("marketplace")).isSubsetOf("tenancy", "shared");
        // orders: pedidos de invitados; lee la oferta visible del portal y reserva stock con la API de offers.
        assertThat(dependenciesOf("orders")).isSubsetOf("tenancy", "audit", "shared", "offers", "marketplace",
                "providers");
        // messaging: conversacion del pedido (fachada publica de orders) y consultas sobre ofertas visibles (marketplace).
        assertThat(dependenciesOf("messaging")).isSubsetOf("tenancy", "audit", "shared", "providers", "orders",
                "marketplace");
        assertThat(dependenciesOf("demo")).isSubsetOf("tenancy", "shared");
        assertThat(dependenciesOf("providers")).isEmpty();
    }

    private Set<String> dependenciesOf(String module) {
        return modules.getModuleByName(module).orElseThrow()
                .getDirectDependencies(modules).stream()
                .map(d -> d.getTargetModule().getIdentifier().toString()).collect(Collectors.toSet());
    }
}
