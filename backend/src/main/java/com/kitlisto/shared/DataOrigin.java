package com.kitlisto.shared;

/**
 * Valor de la columna {@code data_origin} (obligatoria, sin default en la base).
 * En el MVP solo existen los perfiles local, test y demo (ProviderSafetyGuard), asi que todo dato escrito por la
 * aplicacion es sintetico. Cuando exista un perfil con datos reales este valor debera pasar a ser configurable.
 */
public final class DataOrigin {

    public static final String SYNTHETIC = "synthetic";

    private DataOrigin() {
    }
}
