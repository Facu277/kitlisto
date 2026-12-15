package com.kitlisto.messaging;

import com.kitlisto.messaging.MessagingModels.Message;
import com.kitlisto.messaging.MessagingModels.Thread;
import com.kitlisto.messaging.MessagingModels.UnreadByOrder;
import com.kitlisto.orders.OrderAccess;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantTransactional;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/** Mensajes de la libreria (OWNER y STAFF) sobre sus pedidos. RLS por tenant: un pedido ajeno es 404. */
@Service
@TenantTransactional
public class BookstoreMessageService {

    private final OrderAccess access;
    private final MessageThreads threads;
    private final MessageRepository repository;

    BookstoreMessageService(OrderAccess access, MessageThreads threads, MessageRepository repository) {
        this.access = access;
        this.threads = threads;
        this.repository = repository;
    }

    public Thread thread(UUID orderId) {
        return threads.view(access.inBoundTenant(orderId), MessagingModels.BOOKSTORE);
    }

    public Message post(UUID orderId, String body) {
        TenantContext ctx = TenantContextHolder.require();
        return threads.post(access.inBoundTenant(orderId), MessagingModels.BOOKSTORE, ctx.userId(), body);
    }

    public MessagingModels.Report report(UUID orderId, MessagingModels.ReportReason reason) {
        TenantContext ctx = TenantContextHolder.require();
        return threads.report(access.inBoundTenant(orderId), MessagingModels.BOOKSTORE, ctx.userId(), reason);
    }

    public void read(UUID orderId) {
        threads.read(access.inBoundTenant(orderId), MessagingModels.BOOKSTORE);
    }

    public List<UnreadByOrder> unread() {
        return repository.unreadForBookstore(TenantContextHolder.require().tenantId());
    }
}
