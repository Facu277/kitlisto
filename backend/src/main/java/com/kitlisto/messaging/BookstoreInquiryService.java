package com.kitlisto.messaging;

import com.kitlisto.audit.ActorType;
import com.kitlisto.messaging.MessagingModels.Inquiry;
import com.kitlisto.messaging.MessagingModels.InquirySummary;
import com.kitlisto.messaging.MessagingModels.InquiryView;
import com.kitlisto.messaging.MessagingModels.Message;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.PageResult;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantTransactional;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** Bandeja de consultas de la libreria (OWNER y STAFF leen, responden y cierran). RLS por tenant. */
@Service
@TenantTransactional
public class BookstoreInquiryService {

    private final InquiryRepository inquiries;
    private final InquiryThreads threads;

    BookstoreInquiryService(InquiryRepository inquiries, InquiryThreads threads) {
        this.inquiries = inquiries;
        this.threads = threads;
    }

    public PageResult<InquirySummary> list(String status, int page, int size) {
        UUID tenantId = TenantContextHolder.require().tenantId();
        return PageResult.of(inquiries.list(tenantId, status, size, (long) page * size), page, size,
                inquiries.count(tenantId, status));
    }

    public int unread() {
        return inquiries.unreadTotal(TenantContextHolder.require().tenantId());
    }

    public InquiryView get(UUID id) {
        return threads.view(find(id, false), MessagingModels.BOOKSTORE);
    }

    public Message post(UUID id, String body) {
        String text = MessageThreads.normalize(body);
        TenantContext ctx = TenantContextHolder.require();
        return threads.post(find(id, true), MessagingModels.BOOKSTORE, ctx.userId(), text, false);
    }

    public void read(UUID id) {
        threads.markRead(find(id, false), MessagingModels.BOOKSTORE);
    }

    public MessagingModels.Report report(UUID id, MessagingModels.ReportReason reason) {
        Inquiry inquiry = find(id, false);
        if (inquiry.anonymized()) {
            throw new ConflictException(ErrorCodes.CONVERSATION_EMPTY,
                    "Los mensajes de esta consulta ya se borraron por plazo.");
        }
        return threads.report(inquiry, MessagingModels.BOOKSTORE, TenantContextHolder.require().userId(), reason);
    }

    public InquiryView close(UUID id) {
        TenantContext ctx = TenantContextHolder.require();
        return threads.view(threads.close(find(id, true), ActorType.USER, ctx.userId()), MessagingModels.BOOKSTORE);
    }

    private Inquiry find(UUID id, boolean lock) {
        return inquiries.find(TenantContextHolder.require().tenantId(), id, lock)
                .orElseThrow(ResourceNotFoundException::new);
    }
}
