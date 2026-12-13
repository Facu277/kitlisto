package com.kitlisto.providers.safety;

import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Segunda barrera: con el contexto ya armado, verifica que todo bean de un puerto de proveedor sea fake
 * y vuelve a revisar el entorno. Si algo falla, el arranque se aborta.
 */
@Component
public class ProviderSafetyGuard implements SmartInitializingSingleton {

    private final ConfigurableEnvironment environment;
    private final ListableBeanFactory beanFactory;

    public ProviderSafetyGuard(ConfigurableEnvironment environment, ListableBeanFactory beanFactory) {
        this.environment = environment;
        this.beanFactory = beanFactory;
    }

    @Override
    public void afterSingletonsInstantiated() {
        List<String> violations = new ArrayList<>(ProviderSafetyCheck.environmentViolations(environment));
        for (Class<?> port : ProviderSafetyCheck.PROVIDER_PORTS) {
            var beans = beanFactory.getBeansOfType(port);
            if (beans.isEmpty()) {
                violations.add("Falta implementación fake para " + port.getSimpleName());
            }
            violations.addAll(ProviderSafetyCheck.beanViolations(beans));
        }
        if (!violations.isEmpty()) {
            throw new UnsafeProviderConfigurationException(violations);
        }
    }
}
