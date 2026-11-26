package io.docflow.core.check;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;
import io.docflow.core.values.ValueParser;

/**
 * Verifies a date field is parseable and optionally that one date precedes another.
 */
public class DateCheck implements Check {

    private final String id;
    private final String field;
    private final String beforeField;  // nullable — if set: field < beforeField
    private final boolean required;

    public DateCheck(String id, String field, String beforeField) {
        this(id, field, beforeField, false);
    }

    public DateCheck(String id, String field, String beforeField, boolean required) {
        this.id = id;
        this.field = field;
        this.beforeField = beforeField;
        this.required = required;
    }

    public DateCheck(String id, String field) {
        this(id, field, null, false);
    }

    @Override
    public String id() { return id; }

    @Override
    public CheckResult evaluate(ExtractionResult extraction, DocumentText document) {
        FieldValue fv = extraction.get(field);
        if (fv == null || fv.value() == null) {
            if (required) {
                return CheckResult.fail(id,
                    String.format("field '%s' is required but missing or null", field));
            }
            return CheckResult.pass(id);
        }

        String raw = fv.asString();
        if (raw == null || raw.isBlank()) {
            if (required) {
                return CheckResult.fail(id,
                    String.format("field '%s' is required but blank", field));
            }
            return CheckResult.pass(id);
        }

        String normalized = ValueParser.normalizeDate(raw);
        if (normalized == null) {
            return CheckResult.fail(id,
                String.format("field '%s' value '%s' is not a recognizable date", field, raw));
        }

        if (beforeField != null) {
            FieldValue beforeFv = extraction.get(beforeField);
            if (beforeFv != null && beforeFv.value() != null) {
                String beforeRaw = beforeFv.asString();
                String beforeNorm = ValueParser.normalizeDate(beforeRaw);
                if (beforeNorm == null) {
                    return CheckResult.fail(id,
                        String.format("field '%s' value '%s' is not a recognizable date",
                            beforeField, beforeRaw));
                }
                var d1 = ValueParser.parseDate(raw);
                var d2 = ValueParser.parseDate(beforeRaw);
                if (d1 != null && d2 != null && !d1.isBefore(d2) && !d1.isEqual(d2)) {
                    return CheckResult.fail(id,
                        String.format("date '%s' (%s) must be before '%s' (%s)",
                            field, normalized, beforeField, beforeNorm));
                }
            }
        }
        return CheckResult.pass(id);
    }
}
