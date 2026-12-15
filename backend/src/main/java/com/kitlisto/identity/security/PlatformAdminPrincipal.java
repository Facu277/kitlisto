package com.kitlisto.identity.security;

import org.springframework.security.core.AuthenticatedPrincipal;

import java.io.Serializable;
import java.util.UUID;

/**
 * Sesion de un admin de plataforma (6a): sin tenant ni membresia. Con {@code mfaVerified = false} la sesion solo puede
 * configurar el segundo factor (autoridad {@link #MFA_SETUP_AUTHORITY}); con {@code true} tiene {@link #AUTHORITY}.
 */
public record PlatformAdminPrincipal(UUID userId, boolean mfaVerified) implements AuthenticatedPrincipal, Serializable {

    private static final long serialVersionUID = 1L;
    public static final String ROLE = "PLATFORM_ADMIN";
    public static final String AUTHORITY = "ROLE_PLATFORM_ADMIN";
    public static final String MFA_SETUP_ROLE = "PLATFORM_ADMIN_MFA_SETUP";
    public static final String MFA_SETUP_AUTHORITY = "ROLE_PLATFORM_ADMIN_MFA_SETUP";

    public String authority() {
        return mfaVerified ? AUTHORITY : MFA_SETUP_AUTHORITY;
    }

    @Override
    public String getName() {
        return userId.toString();
    }
}
