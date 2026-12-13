package com.kitlisto.providers.safety;

import java.util.List;

/**
 * Se lanza al arrancar si la configuración intenta usar un servicio externo real.
 */
public class UnsafeProviderConfigurationException extends IllegalStateException {

    private final List<String> violations;

    public UnsafeProviderConfigurationException(List<String> violations) {
        this(clean(violations), true);
    }

    private UnsafeProviderConfigurationException(List<String> cleanViolations, boolean marker) {
        super("Arranque bloqueado: KitListo solo admite proveedores fake en local/test/demo. Violaciones: "
                + String.join("; ", cleanViolations));
        this.violations = List.copyOf(cleanViolations);
    }

    /** Defensa en profundidad: sin caracteres de control y con largo acotado, venga de donde venga el texto. */
    private static List<String> clean(List<String> violations) {
        return violations.stream()
                .map(v -> ProviderSafetyCheck.sanitize(v, ProviderSafetyCheck.MAX_VIOLATION_LENGTH))
                .toList();
    }

    public List<String> violations() {
        return violations;
    }
}
