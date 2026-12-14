package com.kitlisto.mappings;

import com.kitlisto.catalog.ProductLookup.ProductSummary;
import com.kitlisto.schoollists.SchoolListModels.PublishedListSummary;
import com.kitlisto.shared.SupplyCategory;

import java.util.List;

/** Modelos de lectura de las equivalencias. */
public final class MappingModels {

    /** Maximo de sustitutos por articulo (product_mapping_role_chk). */
    public static final int MAX_SUBSTITUTES = 5;

    private MappingModels() {
    }

    /** Articulo de la lista con su producto principal (o null) y sus sustitutos en orden. */
    public record ItemMapping(int position, SupplyCategory category, String description, int quantity,
                              boolean mandatory, String notes, ProductSummary primary, List<ProductSummary> substitutes) {

        public boolean mapped() {
            return primary != null;
        }
    }

    /** {@code mandatoryUnmapped}: articulos obligatorios sin producto principal. */
    public record Coverage(int totalItems, int mappedItems, int mandatoryUnmapped) {
    }

    /** Equivalencias de la libreria para una version; {@code current} es false si la version fue reemplazada. */
    public record VersionMapping(PublishedListSummary list, boolean current, Coverage coverage, List<ItemMapping> items) {
    }
}
