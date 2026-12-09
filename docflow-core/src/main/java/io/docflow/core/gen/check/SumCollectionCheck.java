package io.docflow.core.gen.check;

import io.docflow.core.gen.formula.FormulaEvaluator;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

public final class SumCollectionCheck implements GenCheck {
    private static final BigDecimal TOLERANCE = new BigDecimal("0.005");

    private final String collection;
    private final String field;
    private final String total;

    public SumCollectionCheck(String collection, String field, String total) {
        this.collection = collection;
        this.field = field;
        this.total = total;
    }

    @Override public String id() { return "sum_collection:" + collection + "." + field; }

    @Override
    public List<GenCheckResult> evaluate(Map<String, Object> values, Map<String, List<Map<String, Object>>> collections) {
        List<Map<String, Object>> rows = collections.getOrDefault(collection, List.of());
        BigDecimal sum = BigDecimal.ZERO;
        for (Map<String, Object> row : rows) {
            Object v = row.get(field);
            if (v != null) sum = sum.add(FormulaEvaluator.toBigDecimal(v));
        }
        Object totalVal = values.get(total);
        if (totalVal == null) return List.of(GenCheckResult.fail(total, "Total absent : " + total));
        BigDecimal expected = FormulaEvaluator.toBigDecimal(totalVal);
        boolean ok = sum.subtract(expected).abs().compareTo(TOLERANCE) <= 0;
        return List.of(ok
            ? GenCheckResult.ok(total)
            : GenCheckResult.fail(total, "Somme " + sum + " ≠ " + total + " = " + expected));
    }
}
