package io.docflow.core.check;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;
import io.docflow.core.values.ValueParser;

import java.math.BigDecimal;
import java.util.List;

/**
 * sum(list[].subField) == scalarField, within NUM_TOL.
 * Fails if the list or scalar field is missing.
 */
public class ListSumCheck implements Check {

    private final String id;
    private final String listField;
    private final String itemSubField;  // e.g. "amount"
    private final String totalField;

    public ListSumCheck(String id, String listField, String itemSubField, String totalField) {
        this.id = id;
        this.listField = listField;
        this.itemSubField = itemSubField;
        this.totalField = totalField;
    }

    @Override
    public String id() { return id; }

    @Override
    public CheckResult evaluate(ExtractionResult extraction, DocumentText document) {
        FieldValue listFv = extraction.get(listField);
        if (listFv == null || listFv.value() == null) {
            return CheckResult.fail(id,
                String.format("list field '%s' is missing", listField));
        }
        List<FieldValue> items = listFv.asList();
        if (items.isEmpty()) {
            // Empty list — cannot evaluate
            return CheckResult.fail(id,
                String.format("list field '%s' is empty, cannot evaluate sum", listField));
        }

        BigDecimal sum = BigDecimal.ZERO;
        for (int i = 0; i < items.size(); i++) {
            FieldValue item = items.get(i);
            // Items are either direct numeric fields or maps
            BigDecimal v = resolveSubField(item, i);
            if (v == null) {
                return CheckResult.fail(id,
                    String.format("item %d in '%s' has no '%s' field", i, listField, itemSubField));
            }
            sum = sum.add(v);
        }

        FieldValue totalFv = extraction.get(totalField);
        if (totalFv == null || totalFv.value() == null) {
            return CheckResult.fail(id,
                String.format("total field '%s' is missing", totalField));
        }
        BigDecimal total = ValueParser.parseNumber(totalFv.value());
        if (total == null) {
            return CheckResult.fail(id,
                String.format("total field '%s' is not numeric", totalField));
        }

        if (!ValueParser.approxEqual(sum, total)) {
            return CheckResult.fail(id,
                String.format("sum(%s[].%s)=%s != %s=%s",
                    listField, itemSubField, sum.toPlainString(),
                    totalField, total.toPlainString()));
        }
        return CheckResult.pass(id);
    }

    private BigDecimal resolveSubField(FieldValue item, int index) {
        // If the item itself is numeric, use it directly
        if (item.value() instanceof BigDecimal bd) return bd;
        if (item.value() instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        // If item is a list of sub-fields, find itemSubField
        for (FieldValue sub : item.asList()) {
            if (itemSubField.equals(sub.name())) {
                return ValueParser.parseNumber(sub.value());
            }
        }
        // Try parsing the item's value as number
        return ValueParser.parseNumber(item.value());
    }
}
