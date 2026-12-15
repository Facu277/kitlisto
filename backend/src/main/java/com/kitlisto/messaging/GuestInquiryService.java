package com.kitlisto.messaging;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.marketplace.MarketplaceModels.OfferDetail;
import com.kitlisto.marketplace.MarketplaceModels.OrderableOffer;
import com.kitlisto.marketplace.MarketplaceService;
import com.kitlisto.messaging.MessagingModels.CreatedInquiry;
import com.kitlisto.messaging.MessagingModels.Due;
import com.kitlisto.messaging.MessagingModels.Inquiry;
import com.kitlisto.messaging.MessagingModels.InquiryView;
import com.kitlisto.messaging.MessagingModels.Message;
import com.kitlisto.messaging.MessagingModels.NewInquiry;
import com.kitlisto.providers.EmailSender;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.InvalidRequestException;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.ScopedTransactions;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Consultas del comprador invitado sobre una oferta visible (sin pedido). No hay sesion: el tenant sale de la oferta
 * visible (crear) o del enlace privado (resto), y cada paso corre en una transaccion de sistema. Nunca registra en logs
 * ni en auditoria el nombre, el email, el enlace ni el texto.
 */
@Service
public class GuestInquiryService {

    /** Consultas abiertas por email y libreria (anti-spam). */
    static final int MAX_OPEN_PER_EMAIL = 3;
    static final Duration RESEND_WINDOW = Duration.ofMinutes(10);

    private final MarketplaceService marketplace;
    private final ScopedTransactions scopes;
    private final InquiryRepository inquiries;
    private final InquiryThreads threads;
    private final AuditLog audit;

    GuestInquiryService(MarketplaceService marketplace, ScopedTransactions scopes, InquiryRepository inquiries,
                        InquiryThreads threads, AuditLog audit) {
        this.marketplace = marketplace;
        this.scopes = scopes;
        this.inquiries = inquiries;
        this.threads = threads;
        this.audit = audit;
    }

    /** Crea la consulta (o repite la de la misma clave con un enlace nuevo). 404 si la oferta no es visible. */
    public CreatedInquiry create(NewInquiry raw) {
        NewInquiry request = normalize(raw);
        OrderableOffer orderable = marketplace.orderable(request.offerId()); // 404 si no es visible
        String token = InquiryTokens.newToken();
        CreatedInquiry created;
        try {
            created = scopes.inTenant(orderable.sellerTenantId(),
                    () -> createInTenant(orderable.sellerTenantId(), orderable.detail(), request, token));
        } catch (DuplicateKeyException e) {
            throw idempotencyConflict();
        }
        threads.sendBuyerLink(request.buyerEmail(), EmailSender.Template.INQUIRY_CREATED, token);
        return created;
    }

    private CreatedInquiry createInTenant(UUID tenantId, OfferDetail detail, NewInquiry request, String token) {
        Optional<Inquiry> existing = inquiries.findByIdempotencyKey(tenantId, request.idempotencyKey());
        if (existing.isPresent()) {
            Inquiry inquiry = existing.get();
            if (inquiry.anonymized() || !inquiry.offerId().equals(request.offerId())
                    || !request.buyerEmail().equals(inquiry.buyerEmail())) {
                throw idempotencyConflict();
            }
            inquiries.rotateToken(tenantId, inquiry.id(), InquiryTokens.hash(token));
            return new CreatedInquiry(threads.view(inquiry, MessagingModels.BUYER), token, true);
        }
        if (inquiries.countOpenByEmail(tenantId, request.buyerEmail()) >= MAX_OPEN_PER_EMAIL) {
            throw new ConflictException(ErrorCodes.INQUIRY_LIMIT, "Ya tenés " + MAX_OPEN_PER_EMAIL
                    + " consultas abiertas con esta librería. Seguí la conversación desde sus enlaces.");
        }
        Inquiry inquiry = inquiries.insert(tenantId, request.offerId(), detail.offer().title(),
                detail.offer().seller().name(), request.buyerName(), request.buyerEmail(), InquiryTokens.hash(token),
                request.idempotencyKey(), threads.now());
        audit.record(AuditEvent.of("INQUIRY_CREATED", AuditOutcome.SUCCESS, ActorType.GUEST, tenantId, null,
                "conversation", inquiry.id(), Map.of()));
        threads.post(inquiry, MessagingModels.BUYER, null, request.body(), true);
        Inquiry reloaded = inquiries.find(tenantId, inquiry.id(), false).orElseThrow();
        return new CreatedInquiry(threads.view(reloaded, MessagingModels.BUYER), token, false);
    }

    public InquiryView current(String token) {
        Inquiry inquiry = resolve(token);
        return scopes.inTenant(inquiry.tenantId(), () -> threads.view(
                inquiries.find(inquiry.tenantId(), inquiry.id(), false).orElseThrow(ResourceNotFoundException::new),
                MessagingModels.BUYER));
    }

    public Message post(String token, String body) {
        String text = MessageThreads.normalize(body);
        Inquiry inquiry = resolve(token);
        String hash = InquiryTokens.hash(token);
        return scopes.inTenant(inquiry.tenantId(),
                () -> threads.post(locked(inquiry, hash), MessagingModels.BUYER, null, text, false));
    }

    public void read(String token) {
        Inquiry inquiry = resolve(token);
        scopes.inTenant(inquiry.tenantId(), () -> {
            threads.markRead(inquiry, MessagingModels.BUYER);
            return null;
        });
    }

    /** Denuncia la consulta del enlace (tambien si ya esta cerrada, mientras no se haya anonimizado). */
    public MessagingModels.Report report(String token, MessagingModels.ReportReason reason) {
        Inquiry inquiry = resolve(token);
        return scopes.inTenant(inquiry.tenantId(),
                () -> threads.report(inquiry, MessagingModels.BUYER, null, reason));
    }

    public InquiryView close(String token) {
        Inquiry inquiry = resolve(token);
        String hash = InquiryTokens.hash(token);
        return scopes.inTenant(inquiry.tenantId(), () -> threads.view(
                threads.close(locked(inquiry, hash), ActorType.GUEST, null), MessagingModels.BUYER));
    }

    /**
     * Reenvia enlaces nuevos de las consultas abiertas de ese email (los anteriores dejan de valer). No informa si hay
     * consultas: el llamador responde siempre lo mismo. Como mucho un reenvio cada 10 minutos por consulta.
     */
    public void resendLinks(String rawEmail) {
        String mail = normalizeEmail(rawEmail);
        List<Due> open = scopes.withInquiryEmail(mail, () -> inquiries.openByEmail(mail));
        for (Due due : open) {
            String token = InquiryTokens.newToken();
            scopes.inTenant(due.tenantId(), () -> {
                Instant now = threads.now();
                if (inquiries.rotateTokenForResend(due.tenantId(), due.id(), InquiryTokens.hash(token), now,
                        now.minus(RESEND_WINDOW))) {
                    audit.record(AuditEvent.of("INQUIRY_LINK_RESENT", AuditOutcome.SUCCESS, ActorType.GUEST,
                            due.tenantId(), null, "conversation", due.id(), Map.of()));
                    threads.sendBuyerLink(mail, EmailSender.Template.INQUIRY_LINK_RESENT, token);
                }
                return null;
            });
        }
    }

    private Inquiry resolve(String token) {
        if (!InquiryTokens.wellFormed(token)) {
            throw new ResourceNotFoundException();
        }
        String hash = InquiryTokens.hash(token);
        return scopes.withInquiryToken(hash, () -> inquiries.findByTokenHash(hash))
                .filter(i -> !i.anonymized()).orElseThrow(ResourceNotFoundException::new);
    }

    private Inquiry locked(Inquiry inquiry, String hash) {
        return inquiries.lockByToken(inquiry.tenantId(), inquiry.id(), hash).orElseThrow(ResourceNotFoundException::new);
    }

    /** Nombre (2-80) y email obligatorio (minusculas); texto de 1 a 1000 caracteres. */
    static NewInquiry normalize(NewInquiry r) {
        String name = r.buyerName() == null ? "" : r.buyerName().strip().replaceAll("\\s+", " ");
        if (name.length() < 2 || name.length() > 80) {
            throw invalid("Ingresá tu nombre (entre 2 y 80 caracteres).");
        }
        return new NewInquiry(r.offerId(), name, normalizeEmail(r.buyerEmail()), MessageThreads.normalize(r.body()),
                r.idempotencyKey());
    }

    static String normalizeEmail(String raw) {
        String mail = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
        if (mail.isEmpty() || mail.length() > EmailSender.MAX_RECIPIENT_LENGTH
                || !EmailSender.RECIPIENT_PATTERN.matcher(mail).matches()) {
            throw invalid("Ingresá un email válido: es la forma de avisarte cuando la librería responda.");
        }
        return mail;
    }

    private static InvalidRequestException invalid(String message) {
        return new InvalidRequestException(ErrorCodes.INQUIRY_INVALID, message);
    }

    private static ConflictException idempotencyConflict() {
        return new ConflictException(ErrorCodes.IDEMPOTENCY_CONFLICT,
                "Esta solicitud ya se usó para otra consulta. Recargá la página e intentá de nuevo.");
    }
}
