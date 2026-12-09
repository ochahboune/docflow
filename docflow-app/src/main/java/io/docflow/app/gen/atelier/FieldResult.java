package io.docflow.app.gen.atelier;

public record FieldResult(
    String fieldName,
    String source,         // "from_a" | "input" | "formula"
    Object computedValue,
    Object expectedValue,
    boolean matched,
    String error
) {}
