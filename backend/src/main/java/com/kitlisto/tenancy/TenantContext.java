package com.kitlisto.tenancy;

import java.util.Objects;
import java.util.UUID;

/** Tenant y usuario de la solicitud en curso. Siempre derivado de la sesion revalidada, nunca del cliente. */
public record TenantContext(UUID userId, UUID tenantId, UUID membershipId, TenantRole role) {

    public TenantContext {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(membershipId, "membershipId");
        Objects.requireNonNull(role, "role");
    }
}
