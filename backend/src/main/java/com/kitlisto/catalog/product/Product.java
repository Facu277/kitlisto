package com.kitlisto.catalog.product;

import com.kitlisto.shared.SupplyCategory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Producto del catalogo de una libreria. La moneda es siempre ARS (fijada por el servidor). Cada variante (color,
 * tamano) es un producto propio con su SKU. La categoria es la misma de los articulos de las listas.
 */
public record Product(UUID id, String sku, String name, String description, SupplyCategory category, String brand,
                      BigDecimal price, String currency, String status, Instant createdAt, Instant updatedAt) {

    public static final String ACTIVE = "ACTIVE";
    public static final String ARCHIVED = "ARCHIVED";
    public static final String CURRENCY = "ARS";

    /** Datos de un producto nuevo (ya validados y normalizados). */
    public record Draft(String sku, String name, String description, SupplyCategory category, String brand,
                        BigDecimal price) {

        @Override
        public String toString() {
            return "Product.Draft[***]";
        }
    }

    /** Cambio parcial: un campo null no se modifica; descripcion o marca vacias se borran. */
    public record Changes(String name, String description, SupplyCategory category, String brand, BigDecimal price) {

        @Override
        public String toString() {
            return "Product.Changes[***]";
        }
    }

    /**
     * Filtro del listado. {@code query} busca en nombre o SKU sin distinguir mayusculas (los comodines de LIKE se
     * buscan como texto); null en cualquier campo significa sin filtro.
     */
    public record Filter(String status, String query, SupplyCategory category) {

        public static Filter byStatus(String status) {
            return new Filter(status, null, null);
        }
    }
}
