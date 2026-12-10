package io.docflow.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Field is a free-text input the client user fills in. Optional default. */
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
public @interface Input {
    /** Default value when the client hasn't typed anything. */
    String defaultValue() default "";
}
