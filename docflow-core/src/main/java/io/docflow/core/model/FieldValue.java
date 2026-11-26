package io.docflow.core.model;

import java.math.BigDecimal;
import java.util.List;

/**
 * A single extracted field: its parsed value, the raw text as written, and the
 * 1-based line number in the document where it was found.
 */
public record FieldValue(
        String name,
        Object value,        // String | BigDecimal | LocalDate | List<FieldValue>
        String rawText,
        int lineNo           // 0 = not found / not grounded
) {
    public boolean isGrounded() { return lineNo > 0; }

    public boolean isNumeric() { return value instanceof BigDecimal; }

    public BigDecimal asDecimal() {
        if (value instanceof BigDecimal bd) return bd;
        if (value instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        return null;
    }

    public String asString() {
        return value == null ? null : value.toString();
    }

    @SuppressWarnings("unchecked")
    public List<FieldValue> asList() {
        if (value instanceof List<?> l) return (List<FieldValue>) l;
        return List.of();
    }
}
