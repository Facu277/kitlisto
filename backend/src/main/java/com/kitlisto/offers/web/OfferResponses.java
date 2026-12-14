package com.kitlisto.offers.web;

import com.kitlisto.catalog.ProductLookup.ProductSummary;
import com.kitlisto.offers.OfferModels.DepositType;
import com.kitlisto.offers.OfferModels.ItemView;
import com.kitlisto.offers.OfferModels.Offer;
import com.kitlisto.offers.OfferModels.OfferDetail;
import com.kitlisto.offers.OfferModels.OfferSummary;
import com.kitlisto.offers.OfferModels.Readiness;
import com.kitlisto.schoollists.SchoolListModels.PublishedListSummary;
import com.kitlisto.shared.SupplyCategory;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Respuestas de ofertas. Los importes van como texto decimal con 2 decimales ("1234.50"). */
public final class OfferResponses {

    private OfferResponses() {
    }

    static String money(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }

    public record DepositResponse(DepositType type, @Schema(type = "string", example = "10.00") String value) {
    }

    public record OfferResponse(UUID id, UUID listVersionId, String title, String description, String status,
                                @Schema(type = "string", example = "25000.00") String price, String currency,
                                int availableKits, LocalDate validFrom, LocalDate validUntil, boolean payAtStore,
                                DepositResponse deposit, boolean payOnline, int revision, Instant createdAt,
                                Instant updatedAt, String pausedReason, Instant publishedAt) {

        static OfferResponse from(Offer o) {
            return new OfferResponse(o.id(), o.listVersionId(), o.title(), o.description(), o.status(), money(o.price()),
                    o.currency(), o.availableKits(), o.validFrom(), o.validUntil(), o.payAtStore(),
                    o.deposit() == null ? null : new DepositResponse(o.deposit().type(), money(o.deposit().value())),
                    o.payOnline(), o.revision(), o.createdAt(), o.updatedAt(), o.pausedReason(), o.publishedAt());
        }
    }

    public record ProductOption(UUID id, String sku, String name, SupplyCategory category, String brand,
                                @Schema(type = "string", example = "1234.50") String price, String currency,
                                String status) {

        static ProductOption from(ProductSummary p) {
            return p == null ? null : new ProductOption(p.id(), p.sku(), p.name(), p.category(), p.brand(),
                    money(p.price()), p.currency(), p.status());
        }
    }

    public record ItemResponse(int position, SupplyCategory category, String description, Integer requestedQuantity,
                               Boolean mandatory, String notes, List<ProductOption> options, ProductOption product,
                               Integer quantity) {

        static ItemResponse from(ItemView i) {
            return new ItemResponse(i.position(), i.category(), i.description(), i.requestedQuantity(), i.mandatory(),
                    i.notes(), i.options().stream().map(ProductOption::from).toList(), ProductOption.from(i.product()),
                    i.quantity());
        }
    }

    public record OfferDetailResponse(OfferResponse offer, PublishedListSummary list, boolean listCurrent,
                                      List<UUID> storeIds, List<ItemResponse> items,
                                      @Schema(type = "string", example = "31200.00") String suggestedPrice,
                                      Readiness readiness, boolean frozen) {

        static OfferDetailResponse from(OfferDetail d) {
            return new OfferDetailResponse(OfferResponse.from(d.offer()), d.list(), d.listCurrent(), d.storeIds(),
                    d.items().stream().map(ItemResponse::from).toList(), money(d.suggestedPrice()), d.readiness(),
                    d.frozen());
        }
    }

    public record OfferSummaryResponse(OfferResponse offer, PublishedListSummary list, int lineCount) {

        static OfferSummaryResponse from(OfferSummary s) {
            return new OfferSummaryResponse(OfferResponse.from(s.offer()), s.list(), s.lineCount());
        }
    }
}
