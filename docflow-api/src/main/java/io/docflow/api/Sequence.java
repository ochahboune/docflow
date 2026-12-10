package io.docflow.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Field is a per-document sequence number. The engine allocates it ONCE per
 * generated document (the DOCX and the PDF of the same invoice share the
 * same number) and stores the counter per mapping + prefix + year in
 * {@code data\}.
 *
 * <p>{@code format} is a template with {@code {yyyy}} / {@code {yy}} /
 * {@code {seq}} / {@code {seq:N}} placeholders.</p>
 */
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
public @interface Sequence {
    /** e.g. {@code "FAC-{yyyy}-{seq:4}"}. */
    String format();
}
