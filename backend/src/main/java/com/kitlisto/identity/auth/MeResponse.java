package com.kitlisto.identity.auth;

import java.util.UUID;

/** Cuerpo de /auth/me y de la respuesta de login. No incluye hash ni datos de otros usuarios. */
public record MeResponse(UUID userId, String email, String displayName, UUID membershipId, String role, Tenant tenant) {

    /** {@code kind}: BOOKSTORE o INSTITUTION. {@code status}: PENDING o VERIFIED (una institucion publica si VERIFIED). */
    public record Tenant(UUID id, String name, String slug, String kind, String status) {
    }

    @Override
    public String toString() {
        return "MeResponse[userId=" + userId + ", role=" + role + "]";
    }
}
