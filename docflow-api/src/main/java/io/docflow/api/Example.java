package io.docflow.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Placeholder example shown in the client UI next to an editable field.
 * Use plain text that an operator can read ({@code "ex : 19"},
 * {@code "ex : 3 000,00"}), never a format pattern.
 */
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
public @interface Example {
    String value();
}
