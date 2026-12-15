package com.kitlisto.tenancy;

import java.util.Optional;
import java.util.UUID;

/** Consulta de membresias. En 1b cada usuario opera con una sola membresia activa (la mas antigua). */
public interface MembershipDirectory {

    /** Login: membresia activa del usuario (sin tenant previo). */
    Optional<ActiveMembership> findActiveByUser(UUID userId);

    /** Revalidacion por solicitud: la membresia de la sesion sigue existiendo, es del usuario y del tenant, y el tenant no esta suspendido. */
    Optional<ActiveMembership> findActive(UUID userId, UUID membershipId, UUID tenantId);

    /**
     * Email de la cuenta propietaria activa de la libreria, para avisos. Se une a la transaccion actual, que debe estar
     * fijada a ese tenant (RLS de membresias).
     */
    Optional<String> ownerEmail(UUID tenantId);
}
