package com.kitlisto.tenancy;

import java.util.UUID;

/**
 * Fija el contexto RLS de la transaccion en curso. Los valores se aplican con {@code set_config(..., true)}
 * (locales a la transaccion; seguro con pool de conexiones). Exige una transaccion activa.
 * Uso restringido a tenancy, audit y demo (regla ArchUnit); identity usa MembershipDirectory.
 */
public interface RlsSession {

    /** Fija app.tenant_id y app.user_id ({@code userId} puede ser null para dejarlo vacio). */
    void bindTenant(UUID tenantId, UUID userId);

    /** Fija solo app.user_id (login/revalidacion: aun no hay tenant activo). */
    void bindUser(UUID userId);

    /**
     * Para unirse a una transaccion existente: si no tiene contexto lo fija; si ya esta fijada a ese mismo tenant y
     * usuario no hace nada; si esta fijada a otro tenant/usuario lanza IllegalStateException.
     */
    void bindOrVerifyTenant(UUID tenantId, UUID userId);

    /**
     * Modo portal publico: transaccion de solo lectura con app.marketplace = on y sin tenant ni usuario. Exige una
     * transaccion nueva sin contexto previo.
     */
    void bindMarketplace();

    /**
     * Modo enlace de pedido: transaccion de solo lectura con app.order_token_hash = {@code tokenHash} (hex SHA-256)
     * y sin tenant ni usuario: las politicas solo dejan ver el pedido de ese enlace.
     */
    void bindOrderToken(String tokenHash);

    /**
     * Modo busqueda por codigo de pedido (reenvio del enlace): solo lectura, sin tenant ni usuario; solo ve los pedidos
     * no anonimizados con ese codigo ({@code KL-XXXXXXXX}).
     */
    void bindOrderLookup(String code);

    /** Modo enlace de consulta: solo lectura, sin tenant ni usuario; solo ve la consulta de ese enlace. */
    void bindInquiryToken(String tokenHash);

    /** Modo busqueda de consultas por email (reenvio de enlaces): solo lectura; consultas abiertas de ese email. */
    void bindInquiryLookup(String email);

    /** Modo mantenimiento: transaccion de solo lectura con app.maintenance = on, sin tenant ni usuario. */
    void bindMaintenance();

    /**
     * Modo admin de plataforma (6a): app.platform_admin = on y app.user_id = {@code adminUserId}, sin tenant. La base
     * solo lo honra si ese usuario es PLATFORM_ADMIN activo ({@code app_is_platform_admin()}).
     */
    void bindPlatformAdmin(UUID adminUserId);

    /** Modo enlace de invitacion: ve y marca usada solo la invitacion de ese hash (hex SHA-256), sin tenant. */
    void bindInvitationToken(String tokenHash);

    /** Si la transaccion actual esta en modo admin de plataforma. */
    boolean platformAdminBound();

    /** Tenant fijado en la transaccion actual, si lo hay (consulta current_setting). */
    java.util.Optional<UUID> currentTenant();
}
