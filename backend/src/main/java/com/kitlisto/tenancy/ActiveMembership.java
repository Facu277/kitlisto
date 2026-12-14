package com.kitlisto.tenancy;

import java.util.UUID;

/**
 * Membresia vigente (tenant no suspendido) de un usuario. Sin datos personales. {@code tenantStatus} es PENDING o
 * VERIFIED (las instituciones solo publican listas si estan VERIFIED).
 */
public record ActiveMembership(UUID membershipId, UUID userId, UUID tenantId, String tenantName, String tenantSlug,
                               TenantRole role, TenantKind tenantKind, String tenantStatus) {
}
