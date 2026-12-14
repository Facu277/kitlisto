package com.kitlisto.marketplace;

import com.kitlisto.shared.SupplyCategory;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Vistas publicas del portal. Solo datos publicables: sin ids de tenant, stock exacto ni ids de producto. */
public final class MarketplaceModels {

    private MarketplaceModels() {
    }

    /** Formas de cobro filtrables. */
    public enum Payment { STORE, DEPOSIT, ONLINE }

    public record InstitutionResult(String slug, String name, int listCount) {
    }

    /** Lista vigente; {@code offerCount}: ofertas visibles. */
    public record ListResult(UUID versionId, String institutionName, String institutionSlug, int year, String level,
                             String gradeName, String division, int versionNumber, Instant publishedAt,
                             int itemCount, int offerCount) {
    }

    public record ListItem(int position, SupplyCategory category, String description, int quantity, boolean mandatory,
                           String notes) {
    }

    public record ListDetail(ListResult list, List<ListItem> items) {
    }

    public record Deposit(String type, BigDecimal value) {
    }

    public record Seller(String name, String slug) {
    }

    /** Oferta en el listado de una lista: precio, cobertura, retiro y cobro. */
    public record OfferCard(UUID id, String title, Seller seller, BigDecimal price, String currency, Deposit deposit,
                            boolean payAtStore, boolean payOnline, boolean available, LocalDate validUntil,
                            int mandatoryCovered, int mandatoryTotal, int optionalCovered, int optionalTotal,
                            List<String> pickupCities) {
    }

    public record Facets(List<Seller> sellers, List<String> cities) {
    }

    public record OfferSearch(ListResult list, List<OfferCard> offers, Facets facets) {
    }

    public record PickupStore(UUID id, String name, String addressLine, String city, String province, String pickupNotes) {
    }

    public record Substitute(String name, String brand) {
    }

    /** Producto congelado al publicar (sin id, SKU ni precio unitario: el precio es el del kit). */
    public record KitProduct(String name, String brand, int quantity, List<Substitute> substitutes) {
    }

    /** Articulo de la lista y, si esta en el kit, el producto incluido. */
    public record OfferItem(int position, SupplyCategory category, String description, int requestedQuantity,
                            boolean mandatory, String notes, KitProduct product) {
    }

    public record OfferDetail(OfferCard offer, String description, LocalDate validFrom, Instant publishedAt,
                              ListResult list, List<PickupStore> stores, List<OfferItem> items) {
    }

    /**
     * Oferta visible lista para pedir. USO INTERNO del modulo de pedidos: {@code sellerTenantId} nunca se expone por
     * HTTP; el tenant del pedido sale de aca (del servidor), nunca del cliente.
     */
    public record OrderableOffer(UUID sellerTenantId, OfferDetail detail) {
    }

    /** Filtros del listado de ofertas de una lista. */
    public record OfferFilter(Payment payment, String sellerSlug, String city, boolean inStockOnly) {
    }
}
