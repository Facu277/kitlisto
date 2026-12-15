package com.kitlisto.orders;

import com.kitlisto.orders.OrderModels.Order;
import com.kitlisto.providers.EmailSender;
import com.kitlisto.shared.AfterCommit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Avisos al comprador por email simulado (solo si dejo email), enviados despues de confirmar la transaccion. El email
 * nunca lleva datos del pedido ni el enlace privado: remite a la pagina de pedidos, donde se usa el enlace guardado o se
 * pide reenviarlo. El log no lleva destinatarios.
 */
@Component
class OrderNotifier {

    private static final Logger log = LoggerFactory.getLogger(OrderNotifier.class);
    /** Cambios que le importan al comprador (no cada paso interno de la libreria). */
    static final Set<String> NOTIFIED = Set.of(OrderModels.CONFIRMED, OrderModels.REJECTED,
            OrderModels.READY_FOR_PICKUP, OrderModels.EXPIRED);
    static final String BUYER_ORDERS_PATH = "/kits/pedido";

    private final EmailSender email;

    OrderNotifier(EmailSender email) {
        this.email = email;
    }

    void statusChanged(Order before, String to) {
        String recipient = before.buyer().email();
        if (recipient == null || !NOTIFIED.contains(to)) {
            return;
        }
        AfterCommit.run(() -> send(new EmailSender.Notification(recipient, EmailSender.Template.ORDER_STATUS_CHANGED,
                BUYER_ORDERS_PATH)));
    }

    /** Enlace privado nuevo (reenvio): unico email que lleva el enlace, como al crear el pedido. */
    void linkResent(String recipient, String token) {
        AfterCommit.run(() -> send(new EmailSender.Notification(recipient, EmailSender.Template.ORDER_LINK_RESENT,
                "/kits/pedido/" + token)));
    }

    private void send(EmailSender.Notification notification) {
        try {
            email.send(notification);
        } catch (RuntimeException e) {
            log.warn("No se pudo registrar un aviso de pedido ({})", e.getClass().getSimpleName());
        }
    }
}
