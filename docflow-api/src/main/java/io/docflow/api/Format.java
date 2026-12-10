package io.docflow.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * How the value is formatted when rendered into the DOCX and shown in the UI.
 * Pattern follows {@code java.text.DecimalFormat} for numbers, {@code
 * DateTimeFormatter} for dates (e.g. {@code "#,##0.00 DH"}, {@code "dd/MM/yyyy"}).
 */
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
public @interface Format {
    String value();
}
