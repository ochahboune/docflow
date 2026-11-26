package io.docflow.core.check;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;
import io.docflow.core.values.ValueParser;

import java.math.BigDecimal;
import java.util.List;

/**
 * For each line item: qty × unit_price == amount, within NUM_TOL.
 * Unconditional check — applied to every extraction with a lines/items field.
 */
public class LineItemsCheck implements Check {

    private final String id;
    private final String linesField;    // e.g. "lines"
    private final String qtyField;      // e.g. "qty"
    private final String priceField;    // e.g. "unit_price"
    private final String amountField;   // e.g. "amount"

    public LineItemsCheck(String id, String linesField,
                          String qtyField, String priceField, String amountField) {
        this.id = id;
        this.linesField = linesField;
        this.qtyField = qtyField;
        this.priceField = priceField;
        this.amountField = amountField;
    }

    @Override
    public String id() { return id; }

    @Override
    public CheckResult evaluate(ExtractionResult extraction, DocumentText document) {
        FieldValue listFv = extraction.get(linesField);
        if (listFv == null || listFv.value() == null) {
            return CheckResult.pass(id);  // no items: nothing to check
        }
        List<FieldValue> items = listFv.asList();
        if (items.isEmpty()) return CheckResult.pass(id);

        for (int i = 0; i < items.size(); i++) {
            FieldValue item = items.get(i);
            List<FieldValue> subs = item.asList();

            BigDecimal qty    = findField(subs, qtyField);
            BigDecimal price  = findField(subs, priceField);
            BigDecimal amount = findField(subs, amountField);

            // A3: missing sub-field means the check cannot be evaluated → FAIL (Rule 2)
            if (qty == null) {
                return CheckResult.fail(id,
                    String.format("line item %d: sub-field '%s' (qty) is missing — cannot verify",
                        i + 1, qtyField));
            }
            if (price == null) {
                return CheckResult.fail(id,
                    String.format("line item %d: sub-field '%s' (unit_price) is missing — cannot verify",
                        i + 1, priceField));
            }
            if (amount == null) {
                return CheckResult.fail(id,
                    String.format("line item %d: sub-field '%s' (amount) is missing — cannot verify",
                        i + 1, amountField));
            }

            BigDecimal product = qty.multiply(price);
            if (!ValueParser.approxEqual(product, amount)) {
                return CheckResult.fail(id,
                    String.format("line item %d: %s × %s = %s ≠ amount %s",
                        i + 1, qty.toPlainString(), price.toPlainString(),
                        product.toPlainString(), amount.toPlainString()));
            }
        }
        return CheckResult.pass(id);
    }

    private BigDecimal findField(List<FieldValue> subs, String name) {
        for (FieldValue s : subs) {
            if (name.equals(s.name())) return ValueParser.parseNumber(s.value());
        }
        return null;
    }
}
