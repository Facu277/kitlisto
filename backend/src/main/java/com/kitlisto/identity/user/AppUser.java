package com.kitlisto.identity.user;

import java.util.UUID;

/**
 * Fila de app_user necesaria para autenticar. toString() no expone el hash, el email ni el secreto del segundo factor.
 * {@code mfaSecretEnc} esta cifrado (AES-GCM); {@code mfaEnabled} indica que el segundo factor ya se confirmo.
 */
public record AppUser(UUID id, String email, String passwordHash, String displayName, String status,
                      String platformRole, String mfaSecretEnc, boolean mfaEnabled, Long mfaLastStep) {

    public static final String PLATFORM_ADMIN = "PLATFORM_ADMIN";

    public AppUser(UUID id, String email, String passwordHash, String displayName, String status) {
        this(id, email, passwordHash, displayName, status, null, null, false, null);
    }

    public boolean isActive() {
        return "ACTIVE".equals(status);
    }

    public boolean isPlatformAdmin() {
        return PLATFORM_ADMIN.equals(platformRole);
    }

    @Override
    public String toString() {
        return "AppUser[id=" + id + "]";
    }
}
