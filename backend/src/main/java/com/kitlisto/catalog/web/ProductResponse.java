package com.kitlisto.catalog.web;

import com.kitlisto.catalog.product.Product;
import com.kitlisto.shared.SupplyCategory;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/** {@code price} se serializa como texto decimal con 2 decimales ("1234.50"): sin perdida por coma flotante en clientes. */
public record ProductResponse(UUID id, String sku, String name, String description, SupplyCategory category,
                              String brand,
                              @Schema(type = "string", example = "1234.50") String price, String currency,
                              String status, Instant createdAt, Instant updatedAt) {

    static ProductResponse from(Product p) {
        return new ProductResponse(p.id(), p.sku(), p.name(), p.description(), p.category(), p.brand(),
                p.price().setScale(2, RoundingMode.UNNECESSARY).toPlainString(), p.currency(), p.status(),
                p.createdAt(), p.updatedAt());
    }
}
