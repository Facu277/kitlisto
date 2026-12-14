package com.kitlisto.catalog;

import com.kitlisto.shared.SupplyCategory;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * API publica del catalogo para otros modulos (equivalencias, kits): lectura de productos de la libreria de la
 * sesion. Nunca devuelve productos de otro tenant (filtro por tenant y RLS).
 */
public interface ProductLookup {

    String ACTIVE = "ACTIVE";

    /** Datos basicos de un producto. {@code price} con 2 decimales; {@code status} ACTIVE o ARCHIVED. */
    record ProductSummary(UUID id, String sku, String name, SupplyCategory category, String brand, BigDecimal price,
                          String currency, String status) {

        public boolean active() {
            return ACTIVE.equals(status);
        }
    }

    /** Productos propios con esos ids (de cualquier estado); los ids ajenos o inexistentes no aparecen. */
    Map<UUID, ProductSummary> findByIds(Collection<UUID> ids);
}
