package com.kitlisto.catalog.product;

import com.kitlisto.shared.SafeText;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * Fila de importacion ya leida (texto recortado, precio convertido). Lleva las MISMAS restricciones que
 * {@code catalog.web.CreateProductRequest} (lo verifica ImportedProductTest): importar no es una via para saltear
 * las reglas del alta. La categoria se interpreta aparte. toString() no expone contenido.
 */
record ImportedProduct(
        @NotBlank @Size(max = 64) @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9._-]*$") @SafeText String sku,
        @NotBlank @Size(max = 200) @SafeText String name,
        @Size(max = 2000) @SafeText(allowLineBreaks = true) String description,
        @Size(max = 80) @SafeText String brand,
        @NotNull @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal price) {

    @Override
    public String toString() {
        return "ImportedProduct[***]";
    }
}
