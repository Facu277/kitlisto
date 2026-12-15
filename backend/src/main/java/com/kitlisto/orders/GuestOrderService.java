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
import com.kitlisto.offers.OfferModels;
import com.kitlisto.orders.OrderModels.Payment;
import com.kitlisto.providers.EmailSender;
import com.kitlisto.providers.PaymentProvider;
import com.kitlisto.providers.PaymentSimulator;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.ScopedTransactions;
import com.kitlisto.tenancy.TenantDirectory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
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

    private final MarketplaceService marketplace;
    private final ScopedTransactions scopes;
    private final OrderRepository orders;
    private final OrderLifecycle lifecycle;
    private final OfferStockLedger stock;
    private final EmailSender email;
    private final AuditLog audit;
    private final PaymentProvider payments;
    private final ObjectProvider<PaymentSimulator> simulator;
    private final OrderNotifier notifier;

    private final TenantDirectory tenants;
    private final CommissionPolicy commission;
    private final Clock clock;

    GuestOrderService(MarketplaceService marketplace, ScopedTransactions scopes, OrderRepository orders,
                      OrderLifecycle lifecycle, OfferStockLedger stock, EmailSender email, AuditLog audit,
                      PaymentProvider payments, ObjectProvider<PaymentSimulator> simulator, OrderNotifier notifier,
                      TenantDirectory tenants, CommissionPolicy commission, Clock clock) {
        this.tenants = tenants;
        this.commission = commission;
        this.clock = clock;
        this.notifier = notifier;
        this.payments = payments;
        this.simulator = simulator;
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
                request.storeId().toString(), Integer.toString(request.quantity()), request.paymentMethod(),
                request.buyerName(),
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
            return new Created(lifecycle.detail(order), token, true);
        }
        Reservation reservation = stock.reserve(request.offerId(), request.storeId(), request.quantity(),
                detail.publishedAt(), ActorType.GUEST);
        if (OrderModels.ONLINE.equals(request.paymentMethod()) && !tenants.plan(tenantId).onlinePayments()) {
            throw new ConflictException(ErrorCodes.PLAN_FEATURE_UNAVAILABLE,
                    "Esta librería no ofrece pago online. Elegí otra forma de pago.");
        }
        if (!accepts(reservation, request.paymentMethod())) {
            throw new ConflictException(ErrorCodes.OFFER_NOT_ORDERABLE,
                    "Esta oferta no acepta la forma de pago elegida. Elegí otra.");
        }
        BigDecimal total = reservation.unitPrice().multiply(BigDecimal.valueOf(request.quantity()));
        BigDecimal payNow = payNow(request.paymentMethod(), reservation.deposit(), total, request.quantity());
        String status = switch (request.paymentMethod()) {
            case OrderModels.DEPOSIT -> OrderModels.AWAITING_DEPOSIT;
            case OrderModels.ONLINE -> OrderModels.AWAITING_ONLINE_PAYMENT;
            default -> OrderModels.REQUESTED;
        };
        var deadline = lifecycle.now().plus(OrderModels.REQUESTED.equals(status)
                ? OrderLifecycle.CONFIRMATION_WINDOW : lifecycle.paymentWindow());
        Order order = orders.insert(new OrderRepository.Insert(tenantId, OrderTokens.newCode(), request.offerId(),
                request.storeId(), request.quantity(), request.paymentMethod(), reservation.title(),
                detail.offer().seller().name(), reservation.unitPrice(), total, reservation.currency(),
                listLabel(detail.list()), store.name(), address(store), store.pickupNotes(), request.buyerName(),
                request.buyerEmail(), request.buyerPhone(), OrderTokens.hash(token), request.idempotencyKey(),
                requestHash, deadline, status, payNow, total.subtract(payNow)));
        List<OrderItem> items = detail.items().stream().map(GuestOrderService::item).toList();
        orders.insertItems(tenantId, order.id(), items);
        audit.record(AuditEvent.of("ORDER_CREATED", AuditOutcome.SUCCESS, ActorType.GUEST, tenantId, null,
                "customer_order", order.id(), Map.of("quantity", request.quantity(), "method", request.paymentMethod(),
                        "contact", request.buyerEmail() != null && request.buyerPhone() != null ? "EMAIL_AND_PHONE"
                                : request.buyerEmail() != null ? "EMAIL" : "PHONE")));
        return new Created(new OrderDetail(order, items, List.of()), token, false);
    }

    /** Pedido del enlace. 404 si el enlace no existe o el pedido fue anonimizado. */
    public OrderDetail current(String token) {
        Order resolved = resolve(token);
        String hash = OrderTokens.hash(token);
        if (resolved.overdue(lifecycle.now())) {
            scopes.inTenant(resolved.tenantId(), () -> lifecycle.settle(lockByToken(resolved, hash)));
        }
        return scopes.withOrderToken(hash, () -> lifecycle.detail(order(hash)));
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
            return lifecycle.detail(updated);
        });
    }

    /**
     * Pago simulado del pedido del enlace (sena u online), con el resultado elegido en la pantalla de simulacion.
     * Aprobado: el pedido pasa a esperar la confirmacion de la libreria. Rechazado: se puede reintentar con otra clave.
     * Pendiente: se resuelve despues. 404 si no hay simulador (fuera de local/test/demo).
     */
    public OrderDetail pay(String token, PaymentProvider.Status outcome, UUID idempotencyKey) {
        PaymentSimulator sim = requireSimulator();
        if (outcome != PaymentProvider.Status.APPROVED && outcome != PaymentProvider.Status.REJECTED
                && outcome != PaymentProvider.Status.PENDING) {
            throw invalid("Resultado de pago simulado no válido.");
        }
        Order resolved = resolve(token);
        String hash = OrderTokens.hash(token);
        scopes.inTenant(resolved.tenantId(), () -> lifecycle.settle(lockByToken(resolved, hash)));
        return scopes.inTenant(resolved.tenantId(), () -> {
            Order locked = lockByToken(resolved, hash);
            Optional<Payment> replay = orders.findPaymentByKey(locked.tenantId(), idempotencyKey);
            if (replay.isPresent()) {
                if (!replay.get().orderId().equals(locked.id())) {
                    throw idempotencyConflict();
                }
                return lifecycle.detail(locked); // repeticion: mismo resultado, sin cobrar dos veces
            }
            if (!OrderModels.AWAITING_PAYMENT.contains(locked.status())) {
                throw new ConflictException(ErrorCodes.INVALID_ORDER_TRANSITION,
                        "Este pedido no está esperando un pago.", Map.of("status", locked.status()));
            }
            if (orders.payments(locked.id()).stream()
                    .anyMatch(p -> PaymentProvider.Status.PENDING.name().equals(p.status()))) {
                throw new ConflictException(ErrorCodes.PAYMENT_IN_PROGRESS,
                        "Hay un pago pendiente: resolvelo antes de intentar otro.");
            }
            String kind = OrderModels.AWAITING_DEPOSIT.equals(locked.status()) ? OrderModels.DEPOSIT : OrderModels.ONLINE;
            sim.programOutcome(idempotencyKey.toString(), outcome);
            PaymentProvider.Result result = payments.charge(new PaymentProvider.Request(locked.id(),
                    locked.payNowAmount(), locked.currency(), idempotencyKey.toString()));
            Payment payment = orders.insertPayment(locked.tenantId(), locked.id(), kind, locked.payNowAmount(),
                    locked.currency(), idempotencyKey, result.paymentReference(), result.status().name());
            auditPayment(locked, payment);
            recordCommission(locked, payment);
            Order updated = result.status() == PaymentProvider.Status.APPROVED
                    ? lifecycle.paid(locked, ActorType.GUEST) : locked;
            return lifecycle.detail(updated);
        });
    }

    /** Resuelve un pago pendiente del pedido del enlace (aprobado o rechazado). */
    public OrderDetail resolvePayment(String token, UUID paymentId, PaymentProvider.Status outcome) {
        PaymentSimulator sim = requireSimulator();
        if (outcome != PaymentProvider.Status.APPROVED && outcome != PaymentProvider.Status.REJECTED) {
            throw invalid("Un pago pendiente solo se resuelve como aprobado o rechazado.");
        }
        Order resolved = resolve(token);
        String hash = OrderTokens.hash(token);
        // Si el plazo paso, el vencimiento (transaccion propia) da el pago pendiente por vencido.
        scopes.inTenant(resolved.tenantId(), () -> lifecycle.settle(lockByToken(resolved, hash)));
        return scopes.inTenant(resolved.tenantId(), () -> {
            Order locked = lockByToken(resolved, hash);
            Payment payment = orders.findPayment(locked.tenantId(), locked.id(), paymentId)
                    .orElseThrow(ResourceNotFoundException::new);
            if (payment.status().equals(outcome.name())) {
                return lifecycle.detail(locked); // idempotente
            }
            if (!PaymentProvider.Status.PENDING.name().equals(payment.status())) {
                throw new ConflictException(ErrorCodes.INVALID_ORDER_TRANSITION,
                        "Este pago ya no está pendiente.", Map.of("status", payment.status()));
            }
            PaymentProvider.Result result = sim.resolvePending(payment.providerReference(), outcome);
            Payment updated = orders.updatePayment(locked.tenantId(), payment.id(), result.status().name(), null);
            auditPayment(locked, updated);
            recordCommission(locked, updated);
            Order order = locked;
            if (result.status() == PaymentProvider.Status.APPROVED) {
                if (OrderModels.AWAITING_PAYMENT.contains(locked.status())) {
                    order = lifecycle.paid(locked, ActorType.GUEST);
                } else {
                    // Aprobacion tardia de un pedido que ya no espera pago: se devuelve en el acto.
                    lifecycle.refund(locked, updated, ActorType.SYSTEM, null);
                }
            }
            return lifecycle.detail(order);
        });
    }

    /**
     * Reenvia un enlace privado nuevo al email del pedido si el codigo y el email coinciden (el anterior deja de valer).
     * No informa si el pedido existe: el llamador responde siempre lo mismo. Como mucho un reenvio cada 10 minutos.
     */
    public void resendLink(String rawCode, String rawEmail) {
        String code = rawCode == null ? "" : rawCode.strip().toUpperCase(java.util.Locale.ROOT);
        String mail = rawEmail == null ? "" : rawEmail.strip();
        if (!code.matches("KL-[0-9A-F]{8}") || mail.length() > EmailSender.MAX_RECIPIENT_LENGTH
                || !EmailSender.RECIPIENT_PATTERN.matcher(mail).matches()) {
            throw invalid("Revisá el código del pedido (KL-XXXXXXXX) y el email.");
        }
        List<Order> matches = scopes.withOrderCode(code, () -> orders.findByCode(code)).stream()
                .filter(o -> o.buyer().email() != null && o.buyer().email().equalsIgnoreCase(mail))
                .toList();
        for (Order match : matches) {
            String token = OrderTokens.newToken();
            boolean rotated = scopes.inTenant(match.tenantId(), () -> {
                var now = lifecycle.now();
                boolean done = orders.rotateTokenForResend(match.tenantId(), match.id(), OrderTokens.hash(token), now,
                        now.minus(java.time.Duration.ofMinutes(10)));
                if (done) {
                    audit.record(AuditEvent.of("ORDER_LINK_RESENT", AuditOutcome.SUCCESS, ActorType.GUEST,
                            match.tenantId(), null, "customer_order", match.id(), Map.of()));
                }
                return done;
            });
            if (rotated) {
                notifier.linkResent(match.buyer().email(), token);
            }
        }
    }

    private PaymentSimulator requireSimulator() {
        PaymentSimulator sim = simulator.getIfAvailable();
        if (sim == null) {
            throw new ResourceNotFoundException();
        }
        return sim;
    }

    /** Fija la comision simulada de un pago online recien aprobado (tasa del momento; no se recalcula despues). */
    private void recordCommission(Order order, Payment payment) {
        if (OrderModels.ONLINE.equals(payment.kind())
                && PaymentProvider.Status.APPROVED.name().equals(payment.status())) {
            orders.recordCommission(order.tenantId(), payment.id(), commission.rate(), clock.instant());
        }
    }

    private void auditPayment(Order order, Payment payment) {
        audit.record(AuditEvent.of("PAYMENT_" + payment.status(), AuditOutcome.SUCCESS, ActorType.GUEST,
                order.tenantId(), null, "order_payment", payment.id(),
                Map.of("kind", payment.kind(), "amount", payment.amount())));
    }

    static boolean accepts(Reservation offer, String method) {
        return switch (method) {
            case OrderModels.PAY_AT_STORE -> offer.payAtStore();
            case OrderModels.DEPOSIT -> offer.deposit() != null;
            case OrderModels.ONLINE -> offer.payOnline();
            default -> false;
        };
    }

    /**
     * Lo que se paga al pedir, calculado siempre en el servidor. Sena porcentual: porcentaje del total redondeado a
     * centavos. Sena fija: monto por kit por la cantidad, con el total como tope. Online: el total.
     */
    static BigDecimal payNow(String method, OfferModels.Deposit deposit, BigDecimal total, int quantity) {
        return switch (method) {
            case OrderModels.ONLINE -> total;
            case OrderModels.DEPOSIT -> deposit.type() == OfferModels.DepositType.PERCENT
                    ? total.multiply(deposit.value()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
                    : deposit.value().multiply(BigDecimal.valueOf(quantity)).min(total).setScale(2, RoundingMode.HALF_UP);
            default -> BigDecimal.ZERO.setScale(2);
        };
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
        String method = r.paymentMethod() == null ? OrderModels.PAY_AT_STORE : r.paymentMethod();
        if (!OrderModels.PAYMENT_METHODS.contains(method)) {
            throw invalid("Elegí una forma de pago válida.");
        }
        return new NewOrder(r.offerId(), r.storeId(), r.quantity(), method, name, mail, phone, r.idempotencyKey());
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
