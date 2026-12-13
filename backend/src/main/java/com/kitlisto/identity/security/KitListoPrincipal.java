package com.kitlisto.identity.security;

import com.kitlisto.tenancy.TenantRole;
import org.springframework.security.core.AuthenticatedPrincipal;

import java.io.Serializable;
import java.util.UUID;

/**
 * Unico dato de identidad que se guarda en la sesion: ids y rol. Sin email, hash ni nombre.
 * getName() devuelve el userId (es lo que Spring Session guarda en PRINCIPAL_NAME).
 */
public record KitListoPrincipal(UUID userId, UUID membershipId, UUID tenantId, TenantRole role)
        implements AuthenticatedPrincipal, Serializable {

    private static final long serialVersionUID = 1L;

    @Override
    public String getName() {
        return userId.toString();
    }
}
