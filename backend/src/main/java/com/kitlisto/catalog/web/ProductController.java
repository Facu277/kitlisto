package com.kitlisto.catalog.web;

import com.kitlisto.catalog.product.Product;
import com.kitlisto.catalog.product.ProductService;
import com.kitlisto.shared.PageResult;
import com.kitlisto.shared.SafeText;
import com.kitlisto.shared.SupplyCategory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Catalogo de la libreria autenticada. Lectura: OWNER y STAFF. Alta, edicion y archivado: solo OWNER.
 * El tenant nunca viene en la solicitud. DELETE es archivado logico (los productos no se eliminan).
 */
@RestController
@RequestMapping("/api/v1/bookstore/catalog/products")
@Tag(name = "Catálogo", description = "Productos de la librería")
public class ProductController {

    private final ProductService products;

    public ProductController(ProductService products) {
        this.products = products;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Lista paginada de productos (por defecto ACTIVE), con búsqueda por nombre o SKU y categoría")
    public PageResult<ProductResponse> list(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = Product.ACTIVE) @Pattern(regexp = "ACTIVE|ARCHIVED") String status,
            @RequestParam(required = false) @Size(max = 100) @SafeText String q,
            @RequestParam(required = false) SupplyCategory category) {
        return products.list(new Product.Filter(status, q, category), page, size).map(ProductResponse::from);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('BOOKSTORE_OWNER','BOOKSTORE_STAFF')")
    @Operation(summary = "Detalle de un producto")
    public ProductResponse get(@PathVariable UUID id) {
        return ProductResponse.from(products.get(id));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Crea un producto (solo propietario; moneda ARS fija)")
    public ResponseEntity<ProductResponse> create(@Valid @RequestBody CreateProductRequest body) {
        Product created = products.create(new Product.Draft(body.sku(), body.name(), body.description(), body.category(),
                body.brand(), body.price()));
        return ResponseEntity.status(201).header(HttpHeaders.LOCATION, "/api/v1/bookstore/catalog/products/" + created.id())
                .body(ProductResponse.from(created));
    }

    @PatchMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Modifica nombre, descripción, categoría, marca o precio (solo propietario)")
    public ProductResponse update(@PathVariable UUID id, @Valid @RequestBody UpdateProductRequest body) {
        return ProductResponse.from(products.update(id,
                new Product.Changes(body.name(), body.description(), body.category(), body.brand(), body.price())));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('BOOKSTORE_OWNER')")
    @Operation(summary = "Archiva el producto (borrado lógico, idempotente; solo propietario)")
    public ResponseEntity<Void> archive(@PathVariable UUID id) {
        products.archive(id);
        return ResponseEntity.noContent().build();
    }
}
