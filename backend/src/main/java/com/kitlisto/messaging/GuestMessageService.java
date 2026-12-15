package com.kitlisto.messaging;

import com.kitlisto.messaging.MessagingModels.Message;
import com.kitlisto.messaging.MessagingModels.Thread;
import com.kitlisto.orders.OrderAccess;
import com.kitlisto.orders.OrderAccess.OrderRef;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.ScopedTransactions;
import org.springframework.stereotype.Service;

/**
 * Mensajes del comprador invitado. El pedido sale del enlace privado (lectura en modo enlace) y cada paso corre en una
 * transaccion fijada al tenant de ese pedido. 404 si el enlace no existe o el pedido fue anonimizado.
 */
@Service
public class GuestMessageService {

    private final OrderAccess access;
    private final ScopedTransactions scopes;
    private final MessageThreads threads;

    GuestMessageService(OrderAccess access, ScopedTransactions scopes, MessageThreads threads) {
        this.access = access;
        this.scopes = scopes;
        this.threads = threads;
    }

    public Thread thread(String token) {
        OrderRef order = resolve(token);
        return scopes.inTenant(order.tenantId(), () -> threads.view(order, MessagingModels.BUYER));
    }

    public Message post(String token, String body) {
        MessageThreads.normalize(body); // 400 antes de tocar la base
        OrderRef order = resolve(token);
        return scopes.inTenant(order.tenantId(), () -> threads.post(order, MessagingModels.BUYER, null, body));
    }

    /** Denuncia la conversacion del pedido del enlace (sin texto libre; la otra parte no se entera). */
    public MessagingModels.Report report(String token, MessagingModels.ReportReason reason) {
        OrderRef order = resolve(token);
        return scopes.inTenant(order.tenantId(), () -> threads.report(order, MessagingModels.BUYER, null, reason));
    }

    public void read(String token) {
        OrderRef order = resolve(token);
        scopes.inTenant(order.tenantId(), () -> {
            threads.read(order, MessagingModels.BUYER);
            return null;
        });
    }

    private OrderRef resolve(String token) {
        return access.byToken(token).filter(o -> !o.anonymized()).orElseThrow(ResourceNotFoundException::new);
    }
}
