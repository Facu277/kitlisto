package com.kitlisto.tenancy;

import java.util.UUID;

/** Consultas sobre el tenant activo. Debe invocarse dentro de un caso de uso {@link TenantTransactional}. */
public interface TenantDirectory {

    /**
     * Si el tenant activo esta VERIFIED. Bloquea la fila (FOR SHARE) hasta el fin de la transaccion: un cambio de
     * estado concurrente (suspension) espera a que termine el caso de uso que lo consulto.
     */
    boolean isActiveTenantVerified();

    /**
     * Plan del tenant (6c), leido en la transaccion de quien llama, ya fijada a ese tenant. Si no se ve la fila
     * (otro tenant) se asume BASICO, el mas restrictivo.
     */
    TenantPlan plan(UUID tenantId);
}
