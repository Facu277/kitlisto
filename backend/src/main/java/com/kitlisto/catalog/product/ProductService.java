package com.kitlisto.catalog.product;

import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.PageResult;
import com.kitlisto.shared.ResourceNotFoundException;
import com.kitlisto.shared.SupplyCategory;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantTransactional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Casos de uso del catalogo. El tenant sale siempre del TenantContext (sesion revalidada). La auditoria se escribe en
 * la misma transaccion que el cambio; la metadata solo lleva sku y NOMBRES de campos modificados, nunca valores
 * de texto libre.
 */
@Service
@TenantTransactional
public class ProductService {

    private final ProductRepository products;
    private final AuditLog audit;

    ProductService(ProductRepository products, AuditLog audit) {
        this.products = products;
        this.audit = audit;
    }

    public Product create(Product.Draft draft) {
        TenantContext ctx = TenantContextHolder.require();
        Product.Draft normalized = new Product.Draft(draft.sku(), draft.name().strip(), blankToNull(draft.description()),
                draft.category() == null ? SupplyCategory.OTROS : draft.category(), blankToNull(draft.brand()),
                money(draft.price()));
        Product created;
        try {
            created = products.insert(ctx.tenantId(), normalized);
        } catch (DuplicateKeyException duplicate) {
            throw new ConflictException(ErrorCodes.SKU_DUPLICATE, "Ya existe un producto con ese SKU en la librería.");
        }
        audit.record(AuditEvent.of("PRODUCT_CREATED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(),
                "product", created.id(), Map.of("sku", created.sku(), "category", created.category().name())));
        return created;
    }

    /** Cambios parciales: un campo null no se modifica; descripcion o marca en blanco se borran. */
    public Product update(UUID id, Product.Changes changes) {
        TenantContext ctx = TenantContextHolder.require();
        Product current = products.findById(ctx.tenantId(), id, true).orElseThrow(ResourceNotFoundException::new);
        if (Product.ARCHIVED.equals(current.status())) {
            throw new ConflictException(ErrorCodes.PRODUCT_ARCHIVED, "El producto está archivado y no puede modificarse.");
        }
        List<String> changed = new ArrayList<>();
        String newName = current.name();
        String newDescription = current.description();
        SupplyCategory newCategory = current.category();
        String newBrand = current.brand();
        BigDecimal newPrice = current.price();
        if (changes.name() != null && !changes.name().strip().equals(current.name())) {
            newName = changes.name().strip();
            changed.add("name");
        }
        if (changes.description() != null && !Objects.equals(blankToNull(changes.description()), current.description())) {
            newDescription = blankToNull(changes.description());
            changed.add("description");
        }
        if (changes.category() != null && changes.category() != current.category()) {
            newCategory = changes.category();
            changed.add("category");
        }
        if (changes.brand() != null && !Objects.equals(blankToNull(changes.brand()), current.brand())) {
            newBrand = blankToNull(changes.brand());
            changed.add("brand");
        }
        if (changes.price() != null && money(changes.price()).compareTo(current.price()) != 0) {
            newPrice = money(changes.price());
            changed.add("price");
        }
        if (changed.isEmpty()) {
            return current;
        }
        Product updated = products.update(ctx.tenantId(), id, newName, newDescription, newCategory, newBrand, newPrice);
        audit.record(AuditEvent.of("PRODUCT_UPDATED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(),
                "product", id, Map.of("sku", updated.sku(), "changed_fields", changed)));
        return updated;
    }

    /** Archivado logico, idempotente. */
    public void archive(UUID id) {
        TenantContext ctx = TenantContextHolder.require();
        Product current = products.findById(ctx.tenantId(), id, true).orElseThrow(ResourceNotFoundException::new);
        if (Product.ARCHIVED.equals(current.status())) {
            return;
        }
        products.archive(ctx.tenantId(), id);
        audit.record(AuditEvent.of("PRODUCT_ARCHIVED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(),
                "product", id, Map.of("sku", current.sku())));
    }

    @TenantTransactional(readOnly = true)
    public Product get(UUID id) {
        TenantContext ctx = TenantContextHolder.require();
        return products.findById(ctx.tenantId(), id, false).orElseThrow(ResourceNotFoundException::new);
    }

    @TenantTransactional(readOnly = true)
    public PageResult<Product> list(String status, int page, int size) {
        return list(Product.Filter.byStatus(status), page, size);
    }

    @TenantTransactional(readOnly = true)
    public PageResult<Product> list(Product.Filter filter, int page, int size) {
        TenantContext ctx = TenantContextHolder.require();
        Product.Filter normalized = new Product.Filter(filter.status(), blankToNull(filter.query()), filter.category());
        long total = products.count(ctx.tenantId(), normalized);
        List<Product> items = products.list(ctx.tenantId(), normalized, size, (long) page * size);
        return PageResult.of(items, page, size, total);
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
