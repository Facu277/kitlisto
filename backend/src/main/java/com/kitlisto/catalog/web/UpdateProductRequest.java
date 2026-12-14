package com.kitlisto.catalog.web;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.kitlisto.shared.SafeText;
import com.kitlisto.shared.SupplyCategory;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/** Cambio parcial: los campos ausentes no se modifican; descripcion o marca vacias ("") se borran. El SKU es inmutable. toString() no expone contenido. */
public record UpdateProductRequest(
        @Size(min = 1, max = 200) @SafeText String name,
        @Size(max = 2000) @SafeText(allowLineBreaks = true) String description,
        SupplyCategory category,
        @Size(max = 80) @SafeText String brand,
        @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal price) {

    @JsonIgnore
    @Schema(hidden = true)
    @AssertTrue
    public boolean isAnyFieldPresent() {
        return name != null || description != null || category != null || brand != null || price != null;
    }

    @Override
    public String toString() {
        return "UpdateProductRequest[***]";
    }
}
