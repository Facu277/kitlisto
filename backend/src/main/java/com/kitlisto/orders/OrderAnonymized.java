package com.kitlisto.orders;

import java.util.UUID;

/**
 * Evento sincrono publicado al anonimizar un pedido, dentro de la transaccion fijada a su tenant: los modulos que
 * guardan datos ligados al pedido (mensajes) los borran en la misma transaccion.
 */
public record OrderAnonymized(UUID tenantId, UUID orderId) {
}
