package com.kitlisto.offers;

import com.kitlisto.catalog.ProductLookup.ProductSummary;
import com.kitlisto.schoollists.SchoolListModels.PublishedListSummary;
import com.kitlisto.shared.SupplyCategory;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Modelos del modulo de ofertas (records inmutables). */
public final class OfferModels {

    public static final String DRAFT = "DRAFT";
    public static final String CURRENCY = "ARS";
    /** Maximo de lineas por oferta (igual al maximo de articulos de una version de lista). */
    public static final int MAX_LINES = 200;

    private OfferModels() {
    }

    public enum DepositType { FIXED, PERCENT }

    /** Sena: monto fijo (ARS) o porcentaje entero 1..99 del precio. */
    public record Deposit(DepositType type, BigDecimal value) {
    }

    public record Offer(UUID id, UUID listVersionId, String title, String description, String status, BigDecimal price,
                        String currency, int availableKits, LocalDate validFrom, LocalDate validUntil,
                        boolean payAtStore, Deposit deposit, boolean payOnline, int revision, Instant createdAt,
                        Instant updatedAt) {
    }

    /** Linea del kit: producto y cantidad para el articulo en esa posicion de la lista. */
    public record Line(int position, UUID productId, int quantity) {
    }

    /** Datos comerciales completos (reemplazo total). {@code deposit} null = sin sena. */
    public record Settings(String title, String description, BigDecimal price, LocalDate validFrom,
                           LocalDate validUntil, List<UUID> storeIds, boolean payAtStore, Deposit deposit,
                           boolean payOnline) {

        @Override
        public String toString() {
            return "OfferModels.Settings[***]";
        }
    }

    /**
     * Articulo de la lista visto desde la oferta: lo que pide la lista, los productos que la libreria puede usar
     * (principal y sustitutos de sus equivalencias, solo activos) y la linea elegida (product/quantity, o null si el
     * articulo no esta en el kit). Si la lista ya no es visible, los datos del articulo son null.
     */
    public record ItemView(int position, SupplyCategory category, String description, Integer requestedQuantity,
                           Boolean mandatory, String notes, List<ProductSummary> options, ProductSummary product,
                           Integer quantity) {
    }

    /** Lo que falta para publicar (codigos estables) y cuantos articulos obligatorios no estan en el kit. */
    public record Readiness(boolean ready, List<String> missing, int mandatoryMissing) {
    }

    public record OfferDetail(Offer offer, PublishedListSummary list, boolean listCurrent, List<UUID> storeIds,
                              List<ItemView> items, BigDecimal suggestedPrice, Readiness readiness) {
    }

    public record OfferSummary(Offer offer, PublishedListSummary list, int lineCount) {
    }
}
