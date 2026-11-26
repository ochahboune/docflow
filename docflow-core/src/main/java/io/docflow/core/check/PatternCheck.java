package io.docflow.core.check;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;

import java.util.regex.Pattern;

/**
 * Value of a field must match a regex pattern.
 * Null/missing value: fails (cannot evaluate).
 */
public class PatternCheck implements Check {

    private final String id;
    private final String field;
    private final Pattern pattern;
    private final boolean required;

    public PatternCheck(String id, String field, String regex) {
        this(id, field, regex, false);
    }

    public PatternCheck(String id, String field, String regex, boolean required) {
        this.id = id;
        this.field = field;
        this.pattern = Pattern.compile(regex);
        this.required = required;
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
        String value = fv.asString();
        if (!pattern.matcher(value).matches()) {
            return CheckResult.fail(id,
                String.format("field '%s' value '%s' does not match pattern '%s'",
                    field, value, pattern.pattern()));
        }
        return CheckResult.pass(id);
    }
}
