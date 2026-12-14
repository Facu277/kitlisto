package com.kitlisto.mappings.web;

import com.kitlisto.catalog.ProductLookup.ProductSummary;
import com.kitlisto.mappings.MappingModels.Coverage;
import com.kitlisto.mappings.MappingModels.ItemMapping;
import com.kitlisto.mappings.MappingModels.VersionMapping;
import com.kitlisto.schoollists.SchoolListModels.PublishedListSummary;
import com.kitlisto.shared.SupplyCategory;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/** Respuestas de equivalencias. {@code price} va como texto decimal con 2 decimales, igual que en el catálogo. */
public final class MappingResponses {

    private MappingResponses() {
    }

    public record MappedProduct(UUID id, String sku, String name, SupplyCategory category, String brand,
                                @Schema(type = "string", example = "1234.50") String price, String currency,
                                String status) {

        static MappedProduct from(ProductSummary p) {
            return p == null ? null : new MappedProduct(p.id(), p.sku(), p.name(), p.category(), p.brand(),
                    p.price().toPlainString(), p.currency(), p.status());
        }
    }

    public record ItemMappingResponse(int position, SupplyCategory category, String description, int quantity,
                                      boolean mandatory, String notes, MappedProduct primary,
                                      List<MappedProduct> substitutes) {

        static ItemMappingResponse from(ItemMapping i) {
            return new ItemMappingResponse(i.position(), i.category(), i.description(), i.quantity(), i.mandatory(),
                    i.notes(), MappedProduct.from(i.primary()),
                    i.substitutes().stream().map(MappedProduct::from).toList());
        }
    }

    public record VersionMappingResponse(PublishedListSummary list, boolean current, Coverage coverage,
                                         List<ItemMappingResponse> items) {

        static VersionMappingResponse from(VersionMapping v) {
            return new VersionMappingResponse(v.list(), v.current(), v.coverage(),
                    v.items().stream().map(ItemMappingResponse::from).toList());
        }
    }
}
