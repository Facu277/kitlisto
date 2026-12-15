package com.kitlisto.identity.auth;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.UUID;

/**
 * Cuerpo de /auth/me y de la respuesta de login. No incluye hash ni datos de otros usuarios. Para un admin de plataforma
 * {@code role} es PLATFORM_ADMIN, {@code membershipId} y {@code tenant} son null y {@code mfaSetupRequired} indica si
 * todavia debe configurar el segundo factor (para el resto de las cuentas no se envia).
 */
public record MeResponse(UUID userId, String email, String displayName, UUID membershipId, String role, Tenant tenant,
                         @JsonInclude(JsonInclude.Include.NON_NULL) Boolean mfaSetupRequired) {

    public MeResponse(UUID userId, String email, String displayName, UUID membershipId, String role, Tenant tenant) {
        this(userId, email, displayName, membershipId, role, tenant, null);
    }

    /** {@code kind}: BOOKSTORE o INSTITUTION. {@code status}: PENDING o VERIFIED (una institucion publica si VERIFIED). */
    public record Tenant(UUID id, String name, String slug, String kind, String status) {
    }

    @Override
    public String toString() {
        return "MeResponse[userId=" + userId + ", role=" + role + "]";
    }
}
