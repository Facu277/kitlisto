package com.kitlisto.offers.web;

import com.kitlisto.offers.OfferModels;
import com.kitlisto.offers.OfferModels.DepositType;
import com.kitlisto.shared.SafeText;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Cuerpos de las solicitudes de ofertas. Sin tenant, estado ni stock: los fija el servidor (propiedad desconocida = 400). */
public final class OfferRequests {

    private OfferRequests() {
    }

    /** {@code fromMappings}: precargar el kit con el producto principal de cada articulo. */
    public record CreateOfferRequest(@NotNull UUID listVersionId,
                                     @NotBlank @Size(max = 120) @SafeText String title,
                                     boolean fromMappings) {

        @Override
        public String toString() {
            return "CreateOfferRequest[***]";
        }
    }

    public record DepositRequest(@NotNull DepositType type,
                                 @NotNull @DecimalMin("0.01") @Digits(integer = 12, fraction = 2) BigDecimal value) {
    }

    /** Reemplazo completo de los datos comerciales. {@code deposit} null = sin seña. */
    public record OfferSettingsRequest(@NotNull @Min(0) Integer revision,
                                       @NotBlank @Size(max = 120) @SafeText String title,
                                       @Size(max = 1000) @SafeText(allowLineBreaks = true) String description,
                                       @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal price,
                                       LocalDate validFrom,
                                       LocalDate validUntil,
                                       @Size(max = 50) List<@NotNull UUID> storeIds,
                                       boolean payAtStore,
                                       @Valid DepositRequest deposit,
                                       boolean payOnline) {

        @Override
        public String toString() {
            return "OfferSettingsRequest[***]";
        }
    }

    public record LineRequest(@Min(1) @Max(500) int position, @NotNull UUID productId, @Min(1) @Max(999) int quantity) {
    }

    /** Publicar lo que se vio: la revision debe coincidir. */
    public record PublishOfferRequest(@NotNull @Min(0) Integer revision) {
    }

    /** Stock absoluto; {@code expectedAvailableKits} es el valor que vio quien edita (409 STOCK_CHANGED si cambio). */
    public record StockRequest(@NotNull @Min(0) @Max(OfferModels.MAX_STOCK) Integer expectedAvailableKits,
                               @NotNull @Min(0) @Max(OfferModels.MAX_STOCK) Integer availableKits) {
    }

    /** Nueva fecha de fin de una oferta publicada, sin stock o vencida. */
    public record ValidityRequest(@NotNull LocalDate validUntil) {
    }

    /** Reemplazo completo de las lineas del kit. */
    public record OfferItemsRequest(@NotNull @Min(0) Integer revision,
                                    @NotNull @Size(max = 200) List<@NotNull @Valid LineRequest> items) {
    }
}
