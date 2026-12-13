package com.kitlisto.tenancy;

import java.util.UUID;

/** Membresia vigente (libreria no suspendida) de un usuario. Sin datos personales. */
public record ActiveMembership(UUID membershipId, UUID userId, UUID tenantId, String tenantName, String tenantSlug,
                               TenantRole role) {
}
