package com.kitlisto.orders;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.marketplace.MarketplaceModels.ListResult;
import com.kitlisto.marketplace.MarketplaceModels.OfferDetail;
import com.kitlisto.marketplace.MarketplaceModels.OfferItem;
import com.kitlisto.marketplace.MarketplaceModels.OrderableOffer;
import com.kitlisto.marketplace.MarketplaceModels.PickupStore;
import com.kitlisto.marketplace.MarketplaceService;
import com.kitlisto.offers.OfferStockLedger;
import com.kitlisto.offers.OfferStockLedger.Reservation;
import com.kitlisto.orders.OrderModels.Created;
import com.kitlisto.orders.OrderModels.NewOrder;
import com.kitlisto.orders.OrderModels.Order;
import com.kitlisto.orders.OrderModels.OrderDetail;
import com.kitlisto.orders.OrderModels.OrderItem;
import com.kitlisto.providers.EmailSender;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.ScopedTransactions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Casos de uso del comprador invitado. No hay sesion ni TenantContext: el tenant sale de la oferta visible en el portal
 * (crear) o del enlace privado (consultar y cancelar), y cada paso corre en una transaccion de sistema
 * ({@link ScopedTransactions}). Nunca registra en logs ni en auditoria el nombre, el contacto ni el enlace.
 */
@Service
public class GuestOrderService {

    private static final Logger log = LoggerFactory.getLogger(GuestOrderService.class);
    /** Plazo para que la libreria confirme o rechace (decision de producto). */
    static final Duration CONFIRMATION_WINDOW = Duration.ofHours(48);

    private final MarketplaceService marketplace;
    private final ScopedTransactions scopes;
    private final OrderRepository orders;
    private final OrderLifecycle lifecycle;
    private final OfferStockLedger stock;
    private final EmailSender email;
    private final AuditLog audit;

    GuestOrderService(MarketplaceService marketplace, ScopedTransactions scopes, OrderRepository orders,
                      OrderLifecycle lifecycle, OfferStockLedger stock, EmailSender email, AuditLog audit) {
        this.marketplace = marketplace;
        this.scopes = scopes;
        this.orders = orders;
        this.lifecycle = lifecycle;
        this.stock = stock;
        this.email = email;
        this.audit = audit;
    }

    /**
     * Crea el pedido (o repite el de la misma clave de idempotencia con un enlace nuevo: solo se guarda el hash, el
     * anterior deja de valer). 404 si la oferta no es visible; 409 si no hay stock, cambio o no admite pago en local.
     */
    public Created create(NewOrder raw) {
        NewOrder request = normalize(raw);
        OrderableOffer orderable = marketplace.orderable(request.offerId()); // 404 si no es visible
        OfferDetail detail = orderable.detail();
        PickupStore store = detail.stores().stream().filter(s -> s.id().equals(request.storeId())).findFirst()
                .orElseThrow(() -> new ConflictException(ErrorCodes.OFFER_NOT_ORDERABLE,
                        "La sucursal elegida no está disponible para esta oferta."));
        String requestHash = OrderTokens.hash(String.join("|", request.offerId().toString(),
                request.storeId().toString(), Integer.toString(request.quantity()), request.buyerName(),
                String.valueOf(request.buyerEmail()), String.valueOf(request.buyerPhone())));
        String token = OrderTokens.newToken();
        Created created;
        try {
            created = scopes.inTenant(orderable.sellerTenantId(),
                    () -> createInTenant(orderable.sellerTenantId(), detail, store, request, requestHash, token));
        } catch (DuplicateKeyException e) {
            // Clave de idempotencia usada en otro pedido (otra libreria o carrera): nada se reservo (rollback).
            throw idempotencyConflict();
        }
        if (!created.replayed() && request.buyerEmail() != null) {
            sendCreatedEmail(request.buyerEmail(), token);
        }
        return created;
    }

    private Created createInTenant(UUID tenantId, OfferDetail detail, PickupStore store, NewOrder request,
                                   String requestHash, String token) {
        Optional<Order> existing = orders.findByIdempotencyKey(tenantId, request.idempotencyKey());
        if (existing.isPresent()) {
            Order order = existing.get();
            if (!order.requestHash().equals(requestHash) || order.anonymized()) {
                throw idempotencyConflict();
            }
            orders.rotateToken(tenantId, order.id(), OrderTokens.hash(token));
            return new Created(new OrderDetail(order, orders.items(order.id())), token, true);
        }
        if (!detail.offer().payAtStore()) {
            throw new ConflictException(ErrorCodes.OFFER_NOT_ORDERABLE,
                    "Esta oferta solo acepta seña o pago online, que todavía no están disponibles. Consultá en la sucursal.");
        }
        Reservation reservation = stock.reserve(request.offerId(), request.storeId(), request.quantity(),
                detail.publishedAt(), ActorType.GUEST);
        BigDecimal total = reservation.unitPrice().multiply(BigDecimal.valueOf(request.quantity()));
        Order order = orders.insert(new OrderRepository.Insert(tenantId, OrderTokens.newCode(), request.offerId(),
                request.storeId(), request.quantity(), OrderModels.PAY_AT_STORE, reservation.title(),
                detail.offer().seller().name(), reservation.unitPrice(), total, reservation.currency(),
                listLabel(detail.list()), store.name(), address(store), store.pickupNotes(), request.buyerName(),
                request.buyerEmail(), request.buyerPhone(), OrderTokens.hash(token), request.idempotencyKey(),
                requestHash, lifecycle.now().plus(CONFIRMATION_WINDOW)));
        List<OrderItem> items = detail.items().stream().map(GuestOrderService::item).toList();
        orders.insertItems(tenantId, order.id(), items);
        audit.record(AuditEvent.of("ORDER_CREATED", AuditOutcome.SUCCESS, ActorType.GUEST, tenantId, null,
                "customer_order", order.id(), Map.of("quantity", request.quantity(),
                        "contact", request.buyerEmail() != null && request.buyerPhone() != null ? "EMAIL_AND_PHONE"
                                : request.buyerEmail() != null ? "EMAIL" : "PHONE")));
        return new Created(new OrderDetail(order, items), token, false);
    }

    /** Pedido del enlace. 404 si el enlace no existe o el pedido fue anonimizado. */
    public OrderDetail current(String token) {
        Order resolved = resolve(token);
        String hash = OrderTokens.hash(token);
        if (OrderModels.REQUESTED.equals(resolved.status()) && !resolved.expiresAt().isAfter(lifecycle.now())) {
            scopes.inTenant(resolved.tenantId(), () -> lifecycle.settle(lockByToken(resolved, hash)));
        }
        return scopes.withOrderToken(hash, () -> {
            Order order = order(hash);
            return new OrderDetail(order, orders.items(order.id()));
        });
    }

    /** Cancela el pedido del enlace si la libreria aun no empezo a prepararlo; devuelve el stock. */
    public OrderDetail cancel(String token) {
        Order resolved = resolve(token);
        String hash = OrderTokens.hash(token);
        // Primero se vence si corresponde (transaccion propia): un 409 posterior no lo deshace.
        scopes.inTenant(resolved.tenantId(), () -> lifecycle.settle(lockByToken(resolved, hash)));
        return scopes.inTenant(resolved.tenantId(), () -> {
            Order locked = orders.lockByIdAndToken(resolved.tenantId(), resolved.id(), hash)
                    .orElseThrow(ResourceNotFoundException::new);
            Order updated = lifecycle.transition(locked, OrderModels.BUYER_CANCELLABLE, OrderModels.CANCELLED,
                    ActorType.GUEST, null, null,
                    "El pedido ya no se puede cancelar desde acá: la librería ya lo está preparando o está cerrado.");
            return new OrderDetail(updated, orders.items(updated.id()));
        });
    }

    // ---------------------------------------------------------------- auxiliares

    private static final java.util.regex.Pattern PHONE = java.util.regex.Pattern.compile("\\+?[0-9 ()-]{8,20}");

    /** Nombre (2-80) y al menos un contacto valido; vacios = ausentes. Cantidad 1..3. */
    static NewOrder normalize(NewOrder r) {
        String name = r.buyerName() == null ? "" : r.buyerName().strip().replaceAll("\\s+", " ");
        String mail = r.buyerEmail() == null || r.buyerEmail().isBlank() ? null : r.buyerEmail().strip();
        String phone = r.buyerPhone() == null || r.buyerPhone().isBlank() ? null : r.buyerPhone().strip();
        if (name.length() < 2 || name.length() > 80) {
            throw invalid("Ingresá el nombre del adulto responsable (entre 2 y 80 caracteres).");
        }
        if (mail == null && phone == null) {
            throw invalid("Ingresá un email o un teléfono de contacto.");
        }
        if (mail != null && (mail.length() > EmailSender.MAX_RECIPIENT_LENGTH
                || !EmailSender.RECIPIENT_PATTERN.matcher(mail).matches())) {
            throw invalid("El email no es válido.");
        }
        if (phone != null && (!PHONE.matcher(phone).matches() || phone.chars().filter(Character::isDigit).count() < 8)) {
            throw invalid("El teléfono no es válido: usá solo números, espacios, guiones o +.");
        }
        if (r.quantity() < 1 || r.quantity() > OrderModels.MAX_QUANTITY) {
            throw invalid("Podés pedir entre 1 y " + OrderModels.MAX_QUANTITY + " kits.");
        }
        return new NewOrder(r.offerId(), r.storeId(), r.quantity(), name, mail, phone, r.idempotencyKey());
    }

    private static com.kitlisto.shared.InvalidRequestException invalid(String message) {
        return new com.kitlisto.shared.InvalidRequestException(ErrorCodes.ORDER_INVALID, message);
    }

    private Order resolve(String token) {
        if (!OrderTokens.wellFormed(token)) {
            throw new ResourceNotFoundException();
        }
        String hash = OrderTokens.hash(token);
        return scopes.withOrderToken(hash, () -> order(hash));
    }

    private Order order(String hash) {
        return orders.findByTokenHash(hash).orElseThrow(ResourceNotFoundException::new);
    }

    private Order lockByToken(Order order, String hash) {
        return orders.lockByIdAndToken(order.tenantId(), order.id(), hash).orElseThrow(ResourceNotFoundException::new);
    }

    private void sendCreatedEmail(String recipient, String token) {
        try {
            email.send(new EmailSender.Notification(recipient, EmailSender.Template.ORDER_CREATED,
                    "/kits/pedido/" + token));
        } catch (RuntimeException e) {
            // El pedido ya existe y el comprador tiene el enlace en pantalla: el aviso es complementario.
            log.warn("No se pudo registrar el aviso de pedido creado ({})", e.getClass().getSimpleName());
        }
    }

    private static OrderItem item(OfferItem i) {
        var p = i.product();
        return new OrderItem(i.position(), i.category(), i.description(), i.mandatory(), i.requestedQuantity(),
                p == null ? null : p.name(), p == null ? null : p.brand(), p == null ? null : p.quantity());
    }

    static String listLabel(ListResult list) {
        String grade = list.division() == null ? list.gradeName() : list.gradeName() + " " + list.division();
        return list.institutionName() + " · " + grade + " · " + list.year();
    }

    private static String address(PickupStore store) {
        return store.addressLine() + ", " + store.city() + ", " + store.province();
    }

    private static ConflictException idempotencyConflict() {
        return new ConflictException(ErrorCodes.IDEMPOTENCY_CONFLICT,
                "Esta solicitud ya se usó para otro pedido. Recargá la página e intentá de nuevo.");
    }
}
