package io.docflow.app.gen.atelier;

/**
 * Result of a B-side click → field definition.
 * Describes what was created in logic.yaml and (optionally) customer.yaml.
 */
public record ClickBResult(
    String fieldName,
    String source,        // "from_a" | "input"
    String type,          // "text" | "number" | "amount" | "id" | ...
    boolean fieldCreated, // false if the field was already in logic.yaml
    boolean readerCreated,// true when a FROM_A reader was added to customer.yaml
    String message
) {}
