package com.kitlisto.tenancy;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Transacciones de sistema para operaciones sin sesion de libreria (pedidos de compradores invitados y tareas
 * programadas). Cada metodo abre una transaccion NUEVA (falla si ya hay una activa: nunca mezcla contextos) y fija el
 * contexto RLS como primera sentencia. El tenant nunca viene del cliente: lo resuelve el servidor (oferta visible,
 * enlace del pedido o lectura de mantenimiento). Uso restringido por ArchUnit al modulo de pedidos.
 */
public interface ScopedTransactions {

    /** Transaccion de escritura fijada a {@code tenantId}, sin usuario (actor invitado o sistema). */
    <T> T inTenant(UUID tenantId, Supplier<T> work);

    /** Lectura de solo el pedido cuyo enlace tiene este hash (hex SHA-256), sin tenant ni usuario. */
    <T> T withOrderToken(String tokenHash, Supplier<T> work);

    /** Lectura de los pedidos no anonimizados con este codigo (reenvio del enlace), sin tenant ni usuario. */
    <T> T withOrderCode(String code, Supplier<T> work);

    /** Lectura de solo la consulta cuyo enlace tiene este hash (hex SHA-256), sin tenant ni usuario. */
    <T> T withInquiryToken(String tokenHash, Supplier<T> work);

    /** Lectura de las consultas abiertas de este email (normalizado en minusculas), sin tenant ni usuario. */
    <T> T withInquiryEmail(String email, Supplier<T> work);

    /** Lectura de mantenimiento (pedidos pendientes o cerrados de todos los tenants), sin tenant ni usuario. */
    <T> T forMaintenance(Supplier<T> work);

    /**
     * Tenant de la transaccion en curso. Para componentes que se unen a la transaccion de quien llama (de tenant o de
     * {@link #inTenant}).
     *
     * @throws IllegalStateException si no hay transaccion o no esta fijada a un tenant
     */
    UUID requireBoundTenant();
}
