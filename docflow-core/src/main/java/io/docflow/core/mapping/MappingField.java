package io.docflow.core.mapping;

/**
 * Per-field extraction rule in a supplier mapping.
 */
public record MappingField(
        String name,
        String anchor,          // regex pattern to identify the field's label
        PositionRule position,  // where the value is relative to the anchor
        String valuePattern,    // optional regex to extract value from the matched text
        String valueType,       // "string" | "number" | "date"
        boolean required
) {
    public enum PositionRule {
        SAME_LINE,     // value is on the same line as the anchor
        NEXT_LINE,     // value is on the line immediately following the anchor
        BLOCK          // value spans a block of text following the anchor
    }
}
