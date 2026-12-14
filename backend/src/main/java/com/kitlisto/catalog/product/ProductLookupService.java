package com.kitlisto.catalog.product;

import com.kitlisto.catalog.ProductLookup;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantTransactional;
import org.springframework.stereotype.Service;

import java.math.RoundingMode;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Implementacion de {@link ProductLookup} sobre el repositorio del catalogo. */
@Service
@TenantTransactional(readOnly = true)
public class ProductLookupService implements ProductLookup {

    private final ProductRepository products;

    ProductLookupService(ProductRepository products) {
        this.products = products;
    }

    @Override
    public Map<UUID, ProductSummary> findByIds(Collection<UUID> ids) {
        TenantContext ctx = TenantContextHolder.require();
        Map<UUID, ProductSummary> found = new LinkedHashMap<>();
        if (ids.isEmpty()) {
            return found;
        }
        for (Product p : products.findByIds(ctx.tenantId(), List.copyOf(ids))) {
            found.put(p.id(), new ProductSummary(p.id(), p.sku(), p.name(), p.category(), p.brand(),
                    p.price().setScale(2, RoundingMode.UNNECESSARY), p.currency(), p.status()));
        }
        return found;
    }
}
