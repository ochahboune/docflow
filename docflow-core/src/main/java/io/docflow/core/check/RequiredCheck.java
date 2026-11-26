package io.docflow.core.check;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;

/**
 * A field must be present and non-null/non-blank.
 */
public class RequiredCheck implements Check {

    private final String id;
    private final String field;

    public RequiredCheck(String id, String field) {
        this.id = id;
        this.field = field;
    }

    @Override
    public String id() { return id; }

    @Override
    public CheckResult evaluate(ExtractionResult extraction, DocumentText document) {
        FieldValue fv = extraction.get(field);
        if (fv == null || fv.value() == null) {
            return CheckResult.fail(id, String.format("required field '%s' is missing", field));
        }
        if (fv.value() instanceof String s && s.isBlank()) {
            return CheckResult.fail(id, String.format("required field '%s' is blank", field));
        }
        return CheckResult.pass(id);
    }
}
