package io.docflow.core.model;

import java.util.List;
import java.util.Map;

/**
 * Raw output from mapping or AI extraction before checks are applied.
 */
public record ExtractionResult(
        Map<String, FieldValue> fields,  // field name -> value with evidence
        List<String> warnings,           // non-fatal notes (not used for status)
        ProcessingPath path
) {
    public FieldValue get(String name) { return fields.get(name); }

    public boolean has(String name) {
        FieldValue fv = fields.get(name);
        return fv != null && fv.value() != null;
    }
}
