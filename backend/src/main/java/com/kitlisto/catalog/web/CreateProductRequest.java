package com.kitlisto.catalog.web;

import com.kitlisto.shared.SafeText;
import com.kitlisto.shared.SupplyCategory;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * Alta de producto. Sin categoria se usa OTROS. Sin tenant ni moneda: el servidor los fija (una propiedad desconocida se rechaza con 400).
 * {@code price} acepta numero o texto decimal ("1234.50") con hasta 2 decimales. toString() no expone contenido.
 */
public record CreateProductRequest(
        @NotBlank @Size(max = 64) @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9._-]*$") @SafeText String sku,
        @NotBlank @Size(max = 200) @SafeText String name,
        @Size(max = 2000) @SafeText(allowLineBreaks = true) String description,
        SupplyCategory category,
        @Size(max = 80) @SafeText String brand,
        @NotNull @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal price) {

    @Override
    public String toString() {
        return "CreateProductRequest[***]";
    }
}
