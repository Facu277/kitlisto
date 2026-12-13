package com.kitlisto.catalog.product;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Producto del catalogo de una libreria. La moneda es siempre ARS (fijada por el servidor). */
public record Product(UUID id, String sku, String name, String description, BigDecimal price, String currency,
                      String status, Instant createdAt, Instant updatedAt) {

    public static final String ACTIVE = "ACTIVE";
    public static final String ARCHIVED = "ARCHIVED";
    public static final String CURRENCY = "ARS";
}
