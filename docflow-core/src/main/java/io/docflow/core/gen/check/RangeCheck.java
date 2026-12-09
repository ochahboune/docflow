package io.docflow.core.gen.check;

import io.docflow.core.gen.formula.FormulaEvaluator;
import java.math.BigDecimal;
import java.util.*;

public final class RangeCheck implements GenCheck {
    private final String collection; // null for scalar
    private final String field;
    private final BigDecimal min;
    private final BigDecimal max;

    public RangeCheck(String collection, String field, BigDecimal min, BigDecimal max) {
        this.collection = collection;
        this.field = field;
        this.min = min;
        this.max = max;
    }

    @Override public String id() { return "range:" + (collection != null ? collection + "." : "") + field; }

    @Override
    public List<GenCheckResult> evaluate(Map<String, Object> values, Map<String, List<Map<String, Object>>> collections) {
        if (collection != null) {
            List<Map<String, Object>> rows = collections.getOrDefault(collection, List.of());
            List<GenCheckResult> results = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                Object v = rows.get(i).get(field);
                String qualifiedName = collection + "[" + i + "]." + field;
                if (v == null) {
                    results.add(GenCheckResult.fail(qualifiedName, "Champ absent"));
                } else {
                    BigDecimal bd = FormulaEvaluator.toBigDecimal(v);
                    results.add(checkRange(bd, qualifiedName));
                }
            }
            return results;
        } else {
            Object v = values.get(field);
            if (v == null) return List.of(GenCheckResult.fail(field, "Champ absent : " + field));
            return List.of(checkRange(FormulaEvaluator.toBigDecimal(v), field));
        }
    }

    private GenCheckResult checkRange(BigDecimal bd, String name) {
        if (min != null && bd.compareTo(min) < 0)
            return GenCheckResult.fail(name, name + " = " + bd + " < " + min);
        if (max != null && bd.compareTo(max) > 0)
            return GenCheckResult.fail(name, name + " = " + bd + " > " + max);
        return GenCheckResult.ok(name);
    }
}
