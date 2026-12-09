package io.docflow.core.gen.check;

import io.docflow.core.gen.formula.FormulaEvaluator;
import java.math.BigDecimal;
import java.util.*;

public final class AllowedValuesCheck implements GenCheck {
    private final String field;
    private final List<BigDecimal> allowed;

    public AllowedValuesCheck(String field, List<Object> values) {
        this.field = field;
        this.allowed = values.stream().map(FormulaEvaluator::toBigDecimal).toList();
    }

    @Override public String id() { return "allowed_values:" + field; }

    @Override
    public List<GenCheckResult> evaluate(Map<String, Object> values, Map<String, List<Map<String, Object>>> collections) {
        Object v = values.get(field);
        if (v == null) return List.of(GenCheckResult.fail(field, "Champ absent : " + field));
        BigDecimal bd = FormulaEvaluator.toBigDecimal(v);
        boolean ok = allowed.stream().anyMatch(a -> a.compareTo(bd) == 0);
        return List.of(ok
            ? GenCheckResult.ok(field)
            : GenCheckResult.fail(field, field + " = " + v + " n'est pas dans les valeurs autorisées " + allowed));
    }
}
