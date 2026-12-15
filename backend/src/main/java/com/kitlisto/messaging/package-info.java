/**
 * Mensajeria (Fases 5c y 5d).
 *
 * <ul>
 *   <li>Pedidos: una conversacion por pedido entre el comprador (con su enlace privado) y la libreria (OWNER y STAFF).
 *   Se escribe mientras el pedido esta abierto y hasta 30 dias despues de cerrado; los mensajes se borran al
 *   anonimizar el pedido.</li>
 *   <li>Consultas: un comprador invitado pregunta sobre una oferta visible, sin pedido, con enlace privado. Se cierran
 *   a mano o tras 30 dias sin actividad; mensajes y datos del comprador se borran a los 180 dias (pendiente legal).</li>
 * </ul>
 * Solo texto. Los avisos por email simulado nunca incluyen el texto del mensaje.
 *
 * <p>La libreria opera con {@code @TenantTransactional}. El comprador resuelve su pedido con
 * {@link com.kitlisto.orders.OrderAccess} y luego trabaja en una transaccion fijada al tenant de ese pedido.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Messaging",
        allowedDependencies = {"tenancy", "audit", "shared", "providers", "orders", "marketplace"})
package com.kitlisto.messaging;
