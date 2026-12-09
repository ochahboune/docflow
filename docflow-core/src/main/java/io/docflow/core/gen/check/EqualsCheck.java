package io.docflow.core.gen.check;

import io.docflow.core.gen.formula.FormulaEvaluator;
import java.math.BigDecimal;
import java.util.*;

public final class EqualsCheck implements GenCheck {
    private static final BigDecimal TOLERANCE = new BigDecimal("0.005");

    private final String left;
    private final String right;

    public EqualsCheck(String left, String right) {
        this.left = left;
        this.right = right;
    }

    @Override public String id() { return "equals:" + left + "=" + right; }

    @Override
    public List<GenCheckResult> evaluate(Map<String, Object> values, Map<String, List<Map<String, Object>>> collections) {
        Object lv = values.get(left);
        Object rv = values.get(right);
        if (lv == null) return List.of(GenCheckResult.fail(left, "Champ absent : " + left));
        if (rv == null) return List.of(GenCheckResult.fail(right, "Champ absent : " + right));
        try {
            BigDecimal l = FormulaEvaluator.toBigDecimal(lv);
            BigDecimal r = FormulaEvaluator.toBigDecimal(rv);
            boolean ok = l.subtract(r).abs().compareTo(TOLERANCE) <= 0;
            return List.of(ok
                ? GenCheckResult.ok(left)
                : GenCheckResult.fail(left, left + " = " + lv + " ≠ " + right + " = " + rv));
        } catch (Exception e) {
            // Fall back to string equality
            boolean ok = lv.toString().equals(rv.toString());
            return List.of(ok
                ? GenCheckResult.ok(left)
                : GenCheckResult.fail(left, left + " = " + lv + " ≠ " + right + " = " + rv));
        }
    }
}
