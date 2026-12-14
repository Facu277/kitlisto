package com.kitlisto.offers;

import com.kitlisto.audit.ActorType;
import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.offers.OfferModels.Offer;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.tenancy.ScopedTransactions;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * Reservas de stock de pedidos (Fase 5). Se une a la transaccion de quien llama, que debe estar fijada al tenant de la
 * oferta (caso de uso de la libreria o transaccion de sistema del pedido): no abre transacciones propias. Bloquea la
 * oferta (FOR UPDATE) para que dos pedidos simultaneos no vendan el mismo kit. No toca la revision: no choca con las
 * ediciones abiertas (un ajuste manual concurrente recibe STOCK_CHANGED).
 */
@Component
public class OfferStockLedger {

    /** Lo que el pedido copia de la oferta al reservar. */
    public record Reservation(UUID offerId, String title, BigDecimal unitPrice, String currency, boolean payAtStore,
                              OfferModels.Deposit deposit, boolean payOnline) {
    }

    private final OfferRepository offers;
    private final ScopedTransactions scopes;
    private final AuditLog audit;
    private final Clock clock;

    OfferStockLedger(OfferRepository offers, ScopedTransactions scopes, AuditLog audit, Clock clock) {
        this.offers = offers;
        this.scopes = scopes;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * Reserva {@code quantity} kits de una oferta publicada. {@code expectedPublishedAt} es la publicacion que vio el
     * comprador: si la oferta se republico (puede haber cambiado el kit o el precio), 409 OFFER_CHANGED.
     */
    public Reservation reserve(UUID offerId, UUID storeId, int quantity, Instant expectedPublishedAt, ActorType actor) {
        UUID tenantId = scopes.requireBoundTenant();
        Offer offer = offers.findById(tenantId, offerId, true).orElseThrow(ResourceNotFoundException::new);
        LocalDate today = LocalDate.now(clock.withZone(OfferService.ZONE));
        boolean inDates = offer.validUntil() != null && !offer.validUntil().isBefore(today)
                && (offer.validFrom() == null || !offer.validFrom().isAfter(today));
        if (OfferModels.OUT_OF_STOCK.equals(offer.status()) && inDates) {
            throw notEnough();
        }
        if (!OfferModels.PUBLISHED.equals(offer.status()) || !inDates) {
            throw new ConflictException(ErrorCodes.OFFER_NOT_ORDERABLE, "Esta oferta ya no está disponible para pedir.");
        }
        if (expectedPublishedAt == null || !expectedPublishedAt.equals(offer.publishedAt())) {
            throw new ConflictException(ErrorCodes.OFFER_CHANGED,
                    "La oferta cambió desde que la viste. Recargala para ver el kit y el precio actuales.");
        }
        if (!offers.activeStoreOfOffer(tenantId, offerId, storeId)) {
            throw new ConflictException(ErrorCodes.OFFER_NOT_ORDERABLE,
                    "La sucursal elegida ya no está disponible para esta oferta.");
        }
        if (offer.availableKits() < quantity) {
            throw notEnough();
        }
        int remaining = offer.availableKits() - quantity;
        String status = remaining > 0 ? OfferModels.PUBLISHED : OfferModels.OUT_OF_STOCK;
        offers.updateStock(tenantId, offerId, remaining, status);
        audit.record(AuditEvent.of("OFFER_STOCK_RESERVED", AuditOutcome.SUCCESS, actor, tenantId, null, "offer", offerId,
                Map.of("quantity", quantity, "previous", offer.availableKits(), "current", remaining, "status", status)));
        return new Reservation(offerId, offer.title(), offer.price(), offer.currency(), offer.payAtStore(),
                offer.deposit(), offer.payOnline());
    }

    /**
     * Devuelve kits de un pedido cancelado, rechazado o vencido. Una oferta publicada o sin stock recalcula su estado;
     * pausada, vencida o archivada lo conserva (solo suma el stock).
     */
    public void release(UUID offerId, int quantity, ActorType actor, UUID actorUserId) {
        UUID tenantId = scopes.requireBoundTenant();
        Offer offer = offers.findById(tenantId, offerId, true).orElseThrow(ResourceNotFoundException::new);
        int restored = Math.min(OfferModels.MAX_STOCK, offer.availableKits() + quantity);
        String status = offer.status();
        if (OfferModels.PUBLISHED.equals(status) || OfferModels.OUT_OF_STOCK.equals(status)) {
            status = restored > 0 ? OfferModels.PUBLISHED : OfferModels.OUT_OF_STOCK;
        }
        offers.updateStock(tenantId, offerId, restored, status);
        audit.record(AuditEvent.of("OFFER_STOCK_RELEASED", AuditOutcome.SUCCESS, actor, tenantId, actorUserId, "offer",
                offerId, Map.of("quantity", quantity, "previous", offer.availableKits(), "current", restored,
                        "status", status)));
    }

    private static ConflictException notEnough() {
        return new ConflictException(ErrorCodes.NOT_ENOUGH_STOCK,
                "No quedan suficientes kits de esta oferta. Probá con menos unidades o con otra oferta.");
    }
}
