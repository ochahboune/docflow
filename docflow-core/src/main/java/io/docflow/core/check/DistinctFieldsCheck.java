package io.docflow.core.check;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;

import java.util.List;

/**
 * Two confusable fields must not have the same value.
 * E.g. seller_ice != buyer_ice, invoice_date != due_date.
 */
public class DistinctFieldsCheck implements Check {

    private final String id;
    private final List<String> fields;

    public DistinctFieldsCheck(String id, List<String> fields) {
        this.id = id;
        this.fields = fields;
    }

    @Override
    public String id() { return id; }

    @Override
    public CheckResult evaluate(ExtractionResult extraction, DocumentText document) {
        for (int i = 0; i < fields.size(); i++) {
            for (int j = i + 1; j < fields.size(); j++) {
                String nameA = fields.get(i);
                String nameB = fields.get(j);
                FieldValue a = extraction.get(nameA);
                FieldValue b = extraction.get(nameB);
                // A4: either field absent or null → cannot evaluate the distinctness → FAIL (Rule 2)
                if (a == null || a.value() == null) {
                    return CheckResult.fail(id,
                        String.format("confusable field '%s' is missing or null — cannot evaluate pair with '%s'",
                            nameA, nameB));
                }
                if (b == null || b.value() == null) {
                    return CheckResult.fail(id,
                        String.format("confusable field '%s' is missing or null — cannot evaluate pair with '%s'",
                            nameB, nameA));
                }
                String sa = a.asString();
                String sb = b.asString();
                if (sa != null && sa.equalsIgnoreCase(sb)) {
                    return CheckResult.fail(id,
                        String.format("confusable fields '%s' and '%s' have the same value '%s'",
                            nameA, nameB, sa));
                }
            }
        }
        return CheckResult.pass(id);
    }
}
