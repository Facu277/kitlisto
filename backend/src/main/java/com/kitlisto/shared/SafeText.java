package com.kitlisto.shared;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Rechaza caracteres de control U+0000-U+001F (PostgreSQL no acepta NUL en texto; el resto contamina logs y
 * exportaciones). Con {@code allowLineBreaks=true} se admiten solo tab, LF y CR (descripciones).
 */
@Documented
@Constraint(validatedBy = SafeText.Validator.class)
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
public @interface SafeText {

    String message() default "contiene caracteres de control";

    boolean allowLineBreaks() default false;

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<SafeText, CharSequence> {

        private boolean allowLineBreaks;

        @Override
        public void initialize(SafeText annotation) {
            this.allowLineBreaks = annotation.allowLineBreaks();
        }

        @Override
        public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
            if (value == null) {
                return true;
            }
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c < 0x20 && !(allowLineBreaks && (c == '\t' || c == '\n' || c == '\r'))) {
                    return false;
                }
            }
            return true;
        }
    }
}
