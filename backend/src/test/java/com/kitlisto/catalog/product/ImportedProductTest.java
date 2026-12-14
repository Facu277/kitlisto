package com.kitlisto.catalog.product;

import com.kitlisto.catalog.web.CreateProductRequest;
import com.kitlisto.shared.SupplyCategory;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** La importacion aplica exactamente las mismas restricciones que el alta por API, y convierte bien los valores. */
class ImportedProductTest {

    private static Set<String> constraints(Class<?> type, String component) {
        // Las restricciones de Jakarta van al campo o al tipo (TYPE_USE); @SafeText al componente y al campo.
        RecordComponent rc = Arrays.stream(type.getRecordComponents())
                .filter(c -> c.getName().equals(component)).findFirst().orElseThrow();
        Field field;
        try {
            field = type.getDeclaredField(component);
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException(e);
        }
        return Stream.of(rc.getAnnotations(), field.getAnnotations(), field.getAnnotatedType().getAnnotations())
                .flatMap(Arrays::stream).map(Annotation::toString).collect(Collectors.toSet());
    }

    @Test
    void constraintsMatchCreateProductRequest() {
        for (String component : new String[]{"sku", "name", "description", "brand", "price"}) {
            assertThat(constraints(ImportedProduct.class, component)).as(component)
                    .isNotEmpty()
                    .isEqualTo(constraints(CreateProductRequest.class, component));
        }
    }

    @Test
    void parsesPricesWithCommaOrDotAndRejectsThousandsSeparatorsAndSigns() {
        assertThat(ProductImportService.parsePrice("1234,50")).isEqualByComparingTo("1234.50");
        assertThat(ProductImportService.parsePrice(" 1234.5 ")).isEqualByComparingTo("1234.5");
        assertThat(ProductImportService.parsePrice("$ 99")).isEqualByComparingTo("99");
        assertThat(ProductImportService.parsePrice("1.234,50")).isNull();
        assertThat(ProductImportService.parsePrice("-5")).isNull();
        assertThat(ProductImportService.parsePrice("1e3")).isNull();
        assertThat(ProductImportService.parsePrice("abc")).isNull();
        assertThat(ProductImportService.parsePrice("1,234")).as("3 decimales: luego lo rechaza @Digits")
                .isEqualTo(new BigDecimal("1.234"));
    }

    @Test
    void parsesCategoryByCodeOrVisibleNameIgnoringCaseAndAccents() {
        assertThat(ProductImportService.parseCategory("Papelería")).isEqualTo(SupplyCategory.PAPELERIA);
        assertThat(ProductImportService.parseCategory(" GEOMETRIA ")).isEqualTo(SupplyCategory.GEOMETRIA);
        assertThat(ProductImportService.parseCategory("cuadernos")).isEqualTo(SupplyCategory.CUADERNOS);
        assertThat(ProductImportService.parseCategory("Juguetes")).isNull();
    }

    @Test
    void toStringDoesNotExposeContent() {
        assertThat(new ImportedProduct("SKU-SECRETO", "n", null, null, BigDecimal.ONE).toString())
                .doesNotContain("SKU-SECRETO");
    }
}
