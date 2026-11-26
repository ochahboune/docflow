package io.docflow.core.check;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;
import io.docflow.core.values.ValueParser;

import java.math.BigDecimal;
import java.util.List;

/**
 * For each item in list: qty * price == amount, within NUM_TOL.
 * Mirrors Python's line_product rule type.
 */
public class LineProductCheck implements Check {

    private final String id;
    private final String listField;
    private final String qtyField;
    private final String priceField;
    private final String amountField;

    public LineProductCheck(String id, String listField,
                            String qtyField, String priceField, String amountField) {
        this.id = id;
        this.listField = listField;
        this.qtyField = qtyField;
        this.priceField = priceField;
        this.amountField = amountField;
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
            return CheckResult.pass(id);  // no items: nothing to check
        }

        for (int i = 0; i < items.size(); i++) {
            FieldValue item = items.get(i);
            List<FieldValue> subs = item.asList();

            BigDecimal qty    = findSub(subs, qtyField);
            BigDecimal price  = findSub(subs, priceField);
            BigDecimal amount = findSub(subs, amountField);

            if (qty == null || price == null || amount == null) {
                return CheckResult.fail(id,
                    String.format("item %d missing %s/%s/%s fields",
                        i, qtyField, priceField, amountField));
            }

            BigDecimal product = qty.multiply(price);
            if (!ValueParser.approxEqual(product, amount)) {
                return CheckResult.fail(id,
                    String.format("item %d: %s*%s=%s != %s=%s",
                        i, qty.toPlainString(), price.toPlainString(),
                        product.toPlainString(), amountField, amount.toPlainString()));
            }
        }
        return CheckResult.pass(id);
    }

    private BigDecimal findSub(List<FieldValue> subs, String name) {
        for (FieldValue s : subs) {
            if (name.equals(s.name())) {
                return ValueParser.parseNumber(s.value());
            }
        }
        return null;
    }
}
