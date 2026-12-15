/**
 * Mensajeria (Fase 5c): una conversacion por pedido entre el comprador (con su enlace privado) y la libreria (OWNER y
 * STAFF). Solo texto; se escribe mientras el pedido esta abierto y hasta 30 dias despues de cerrado; los mensajes se
 * borran al anonimizar el pedido. Los avisos por email simulado nunca incluyen el texto del mensaje.
 *
 * <p>La libreria opera con {@code @TenantTransactional}. El comprador resuelve su pedido con
 * {@link com.kitlisto.orders.OrderAccess} y luego trabaja en una transaccion fijada al tenant de ese pedido.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Messaging",
        allowedDependencies = {"tenancy", "audit", "shared", "providers", "orders"})
package com.kitlisto.messaging;
