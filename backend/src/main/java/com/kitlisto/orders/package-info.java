/**
 * Pedidos (Fase 5a): un pedido = una oferta = una libreria. Lo crea un comprador invitado (sin cuenta) con datos
 * minimos del adulto responsable (nombre y email o telefono; nunca datos de alumnos) y recibe un enlace privado
 * (token aleatorio; solo se guarda su hash). Al pedir se reserva stock en la misma transaccion; la libreria confirma o
 * rechaza dentro de 48 h (si no, vence y se libera). Pago en el local; sena y pago online llegan en 5b.
 *
 * <p>Los casos de uso de la libreria son {@code @TenantTransactional}. Los del comprador y las tareas programadas usan
 * {@link com.kitlisto.tenancy.ScopedTransactions}: el tenant sale de la oferta visible o del enlace, nunca del cliente.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Orders",
        allowedDependencies = {"tenancy", "audit", "shared", "offers", "marketplace", "providers"})
package com.kitlisto.orders;
