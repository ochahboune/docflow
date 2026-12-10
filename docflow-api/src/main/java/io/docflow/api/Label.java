package io.docflow.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Human-facing label on a TargetDto field. Pair with the role annotation
 * ({@link Input}/{@link FromSource}/{@link Computed}/{@link Hidden}/{@link Sequence})
 * to tell the client UI how to render the field.
 */
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
public @interface Label {
    String value();
}
