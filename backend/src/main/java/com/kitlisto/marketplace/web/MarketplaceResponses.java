package com.kitlisto.marketplace.web;

import com.kitlisto.marketplace.MarketplaceModels.Deposit;
import com.kitlisto.marketplace.MarketplaceModels.Facets;
import com.kitlisto.marketplace.MarketplaceModels.ListResult;
import com.kitlisto.marketplace.MarketplaceModels.OfferCard;
import com.kitlisto.marketplace.MarketplaceModels.OfferDetail;
import com.kitlisto.marketplace.MarketplaceModels.OfferItem;
import com.kitlisto.marketplace.MarketplaceModels.OfferSearch;
import com.kitlisto.marketplace.MarketplaceModels.PickupStore;
import com.kitlisto.marketplace.MarketplaceModels.Seller;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Respuestas publicas. Importes como texto decimal con 2 decimales ("1234.50"). */
public final class MarketplaceResponses {

    private MarketplaceResponses() {
    }

    static String money(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }

    public record DepositResponse(String type, @Schema(type = "string", example = "20.00") String value) {

        static DepositResponse from(Deposit d) {
            return d == null ? null : new DepositResponse(d.type(), money(d.value()));
        }
    }

    public record OfferCardResponse(UUID id, String title, Seller seller,
                                    @Schema(type = "string", example = "25000.00") String price, String currency,
                                    DepositResponse deposit, boolean payAtStore, boolean payOnline, boolean available,
                                    LocalDate validUntil, int mandatoryCovered, int mandatoryTotal,
                                    int optionalCovered, int optionalTotal, List<String> pickupCities) {

        static OfferCardResponse from(OfferCard c) {
            return new OfferCardResponse(c.id(), c.title(), c.seller(), money(c.price()), c.currency(),
                    DepositResponse.from(c.deposit()), c.payAtStore(), c.payOnline(), c.available(), c.validUntil(),
                    c.mandatoryCovered(), c.mandatoryTotal(), c.optionalCovered(), c.optionalTotal(), c.pickupCities());
        }
    }

    public record OfferSearchResponse(ListResult list, List<OfferCardResponse> offers, Facets facets) {

        static OfferSearchResponse from(OfferSearch s) {
            return new OfferSearchResponse(s.list(), s.offers().stream().map(OfferCardResponse::from).toList(),
                    s.facets());
        }
    }

    public record OfferDetailResponse(OfferCardResponse offer, String description, LocalDate validFrom,
                                      Instant publishedAt, ListResult list, List<PickupStore> stores,
                                      List<OfferItem> items) {

        static OfferDetailResponse from(OfferDetail d) {
            return new OfferDetailResponse(OfferCardResponse.from(d.offer()), d.description(), d.validFrom(),
                    d.publishedAt(), d.list(), d.stores(), d.items());
        }
    }
}
