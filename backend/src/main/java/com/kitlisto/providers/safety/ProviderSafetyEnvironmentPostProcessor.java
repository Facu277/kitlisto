package com.kitlisto.providers.safety;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.List;

/**
 * Primera barrera: revisa el entorno antes de crear cualquier bean (conexiones, SDKs, base de datos).
 * Registrado en {@code META-INF/spring.factories}. Corre después de cargar application*.yml.
 */
public class ProviderSafetyEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        List<String> violations = ProviderSafetyCheck.environmentViolations(environment);
        if (!violations.isEmpty()) {
            throw new UnsafeProviderConfigurationException(violations);
        }
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
