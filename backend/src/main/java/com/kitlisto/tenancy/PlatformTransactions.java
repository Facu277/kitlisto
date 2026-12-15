package com.kitlisto.tenancy;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Transacciones de plataforma (6a), fuera de cualquier tenant. Cada metodo abre una transaccion NUEVA (falla si ya hay
 * una activa) y fija el contexto RLS como primera sentencia. Uso restringido por ArchUnit al modulo de identidad.
 */
public interface PlatformTransactions {

    /**
     * Escritura en modo admin de plataforma con {@code adminUserId}. La base solo abre el modo si ese usuario es
     * PLATFORM_ADMIN activo: con cualquier otro usuario las politicas no coinciden con nada.
     */
    <T> T asPlatformAdmin(UUID adminUserId, Supplier<T> work);

    /** Igual que {@link #asPlatformAdmin} pero de solo lectura. */
    <T> T readAsPlatformAdmin(UUID adminUserId, Supplier<T> work);

    /** Lectura y marca de uso de la invitacion cuyo enlace tiene este hash (hex SHA-256), sin tenant ni usuario. */
    <T> T withInvitationToken(String tokenHash, Supplier<T> work);
}
