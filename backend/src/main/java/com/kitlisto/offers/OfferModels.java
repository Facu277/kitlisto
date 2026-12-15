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
    public static final String PUBLISHED = "PUBLISHED";
    public static final String PAUSED = "PAUSED";
    public static final String OUT_OF_STOCK = "OUT_OF_STOCK";
    public static final String EXPIRED = "EXPIRED";
    public static final String ARCHIVED = "ARCHIVED";
    /** Motivos de pausa (offer_paused_reason_chk). */
    public static final String PAUSED_MANUAL = "MANUAL";
    public static final String PAUSED_LIST_CHANGED = "LIST_CHANGED";
    public static final String PAUSED_LIST_UNAVAILABLE = "LIST_UNAVAILABLE";
    /** Tope de kits declarables por oferta (stock manual). */
    public static final int MAX_STOCK = 100_000;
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
                        Instant updatedAt, String pausedReason, Instant publishedAt) {

        /** Publicada, sin stock o vencida: el kit esta congelado y solo cambian el stock y la fecha de fin. */
        public boolean live() {
            return PUBLISHED.equals(status) || OUT_OF_STOCK.equals(status) || EXPIRED.equals(status);
        }

        /** Borrador o pausada: se editan el kit y los datos comerciales. */
        public boolean editable() {
            return DRAFT.equals(status) || PAUSED.equals(status);
        }
    }

    /** Sustituto congelado al publicar ("puede reemplazarse por..."): solo nombre y marca. */
    public record Substitute(String name, String brand) {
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
     * articulo no esta en el kit). Si la lista ya no es visible, los datos del articulo son null. En una oferta
     * publicada (o archivada despues de publicarse) {@code product} es la copia congelada al publicar.
     */
    public record ItemView(int position, SupplyCategory category, String description, Integer requestedQuantity,
                           Boolean mandatory, String notes, List<ProductSummary> options, ProductSummary product,
                           Integer quantity) {
    }

    /** Lo que falta para publicar (codigos estables) y cuantos articulos obligatorios no estan en el kit. */
    public record Readiness(boolean ready, List<String> missing, int mandatoryMissing) {
    }

    /** Uso del plan (6c). {@code limit} null = sin limite. */
    public record PlanUsage(com.kitlisto.tenancy.TenantPlan plan, int visibleOffers, Integer limit) {
    }

    /** {@code frozen}: los productos de las lineas son la copia del momento de publicar. */
    public record OfferDetail(Offer offer, PublishedListSummary list, boolean listCurrent, List<UUID> storeIds,
                              List<ItemView> items, BigDecimal suggestedPrice, Readiness readiness, boolean frozen) {
    }

    public record OfferSummary(Offer offer, PublishedListSummary list, int lineCount) {
    }
}
