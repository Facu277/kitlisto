package com.kitlisto.shared;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SafeTextAndPageResultTest {

    record Strict(@SafeText String value) {
    }

    record Multiline(@SafeText(allowLineBreaks = true) String value) {
    }

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void strictRejectsEveryControlCharacterBelow0x20() {
        for (int c = 0; c < 0x20; c++) {
            assertThat(validator.validate(new Strict("a" + (char) c + "b"))).as("U+%04X", c).hasSize(1);
        }
        assertThat(validator.validate(new Strict("Cuaderno N°3 ñ 😀 \u007f"))).isEmpty();
        assertThat(validator.validate(new Strict(null))).isEmpty();
    }

    @Test
    void multilineAllowsOnlyTabLfAndCr() {
        assertThat(validator.validate(new Multiline("a\tb\nc\r\nd"))).isEmpty();
        assertThat(validator.validate(new Multiline("a\u0000b"))).hasSize(1);
        assertThat(validator.validate(new Multiline("a\u000bb"))).hasSize(1);
        assertThat(validator.validate(new Multiline("a\u001bb"))).hasSize(1);
    }

    @Test
    void pageResultComputesPagesAndMaps() {
        PageResult<Integer> page = PageResult.of(List.of(1, 2), 1, 2, 5);
        assertThat(page.totalPages()).isEqualTo(3);
        assertThat(page.map(i -> "n" + i).items()).containsExactly("n1", "n2");
        assertThat(PageResult.of(List.of(), 0, 20, 0).totalPages()).isZero();
    }

    @Test
    void errorCodesDefaultByStatus() {
        assertThat(ErrorCodes.forStatus(404)).isEqualTo("NOT_FOUND");
        assertThat(ErrorCodes.forStatus(500)).isEqualTo("INTERNAL_ERROR");
        assertThat(ErrorCodes.forStatus(418)).isEqualTo("HTTP_418");
    }
}
