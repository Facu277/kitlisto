package com.kitlisto.messaging;

import com.kitlisto.orders.OrderAnonymized;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Al anonimizar un pedido borra su conversacion y mensajes, en la misma transaccion fijada al tenant del pedido. */
@Component
class OrderMessagesCleanup {

    private final MessageRepository repository;

    OrderMessagesCleanup(MessageRepository repository) {
        this.repository = repository;
    }

    @EventListener
    void on(OrderAnonymized event) {
        repository.deleteForOrder(event.tenantId(), event.orderId());
    }
}
