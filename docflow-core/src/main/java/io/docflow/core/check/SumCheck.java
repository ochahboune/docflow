package io.docflow.core.check;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;
import io.docflow.core.values.ValueParser;

import java.math.BigDecimal;
import java.util.List;

/**
 * sum(addends) == total, within NUM_TOL.
 * Fails if any referenced field is missing or not numeric.
 */
public class SumCheck implements Check {

    private final String id;
    private final List<String> addendFields;
    private final String totalField;

    public SumCheck(String id, List<String> addendFields, String totalField) {
        this.id = id;
        this.addendFields = addendFields;
        this.totalField = totalField;
    }

    @Override
    public String id() { return id; }

    @Override
    public CheckResult evaluate(ExtractionResult extraction, DocumentText document) {
        BigDecimal sum = BigDecimal.ZERO;
        for (String field : addendFields) {
            FieldValue fv = extraction.get(field);
            if (fv == null || fv.value() == null) {
                // Missing addend field — cannot evaluate — FAIL
                return CheckResult.fail(id,
                    String.format("field '%s' is missing, cannot evaluate sum", field));
            }
            BigDecimal v = ValueParser.parseNumber(fv.value());
            if (v == null) {
                return CheckResult.fail(id,
                    String.format("field '%s' value '%s' is not numeric", field, fv.value()));
            }
            sum = sum.add(v);
        }

        FieldValue totalFv = extraction.get(totalField);
        if (totalFv == null || totalFv.value() == null) {
            return CheckResult.fail(id,
                String.format("field '%s' is missing, cannot evaluate sum", totalField));
        }
        BigDecimal total = ValueParser.parseNumber(totalFv.value());
        if (total == null) {
            return CheckResult.fail(id,
                String.format("field '%s' value '%s' is not numeric", totalField, totalFv.value()));
        }

        if (!ValueParser.approxEqual(sum, total)) {
            return CheckResult.fail(id,
                String.format("%s=%s != %s=%s",
                    String.join("+", addendFields), sum.toPlainString(),
                    totalField, total.toPlainString()));
        }
        return CheckResult.pass(id);
    }
}
