package com.kitlisto;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica los límites del monolito modular: sin dependencias cíclicas ni accesos a internos de otros módulos.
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
}
