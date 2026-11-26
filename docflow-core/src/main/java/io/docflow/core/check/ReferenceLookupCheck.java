package io.docflow.core.check;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;

import java.util.Set;
import java.util.function.Supplier;

/**
 * A field value must appear in a reference table (e.g. product catalogue, known ICE list).
 * The reference set is loaded lazily via a supplier.
 */
public class ReferenceLookupCheck implements Check {

    private final String id;
    private final String field;
    private final Supplier<Set<String>> referenceSupplier;
    private final boolean caseSensitive;

    public ReferenceLookupCheck(String id, String field,
                                Supplier<Set<String>> referenceSupplier,
                                boolean caseSensitive) {
        this.id = id;
        this.field = field;
        this.referenceSupplier = referenceSupplier;
        this.caseSensitive = caseSensitive;
    }

    @Override
    public String id() { return id; }

    @Override
    public CheckResult evaluate(ExtractionResult extraction, DocumentText document) {
        FieldValue fv = extraction.get(field);
        if (fv == null || fv.value() == null) {
            return CheckResult.fail(id,
                String.format("field '%s' is missing or null — cannot verify against reference table", field));
        }

        String value = fv.asString();
        Set<String> ref = referenceSupplier.get();

        boolean found = caseSensitive
            ? ref.contains(value)
            : ref.stream().anyMatch(r -> r.equalsIgnoreCase(value));

        if (!found) {
            return CheckResult.fail(id,
                String.format("field '%s' value '%s' not found in reference table", field, value));
        }
        return CheckResult.pass(id);
    }
}
