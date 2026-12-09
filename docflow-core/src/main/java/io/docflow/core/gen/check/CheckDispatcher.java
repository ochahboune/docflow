package io.docflow.core.gen.check;

import io.docflow.core.gen.formula.FormulaEvaluator;
import io.docflow.core.gen.model.CheckDef;
import java.math.BigDecimal;
import java.util.*;

public final class CheckDispatcher {

    public static List<GenCheck> build(List<CheckDef> defs) {
        List<GenCheck> checks = new ArrayList<>();
        for (CheckDef def : defs) {
            checks.add(build(def));
        }
        return checks;
    }

    private static GenCheck build(CheckDef def) {
        return switch (def.type()) {
            case "required" -> {
                List<String> fields = def.paramList("fields").stream()
                    .map(Object::toString).toList();
                yield new RequiredCheck(fields);
            }
            case "allowed_values" -> {
                String field = def.param("fields") != null
                    ? def.param("fields").toString()
                    : def.param("field").toString();
                yield new AllowedValuesCheck(field, def.paramList("values"));
            }
            case "range" -> {
                String collection = def.param("collection") != null ? def.param("collection").toString() : null;
                String field = def.param("field").toString();
                Object minObj = def.param("min");
                Object maxObj = def.param("max");
                BigDecimal min = minObj != null ? FormulaEvaluator.toBigDecimal(minObj) : null;
                BigDecimal max = maxObj != null ? FormulaEvaluator.toBigDecimal(maxObj) : null;
                yield new RangeCheck(collection, field, min, max);
            }
            case "sum_collection" -> {
                String collection = def.param("collection").toString();
                String field = def.param("field").toString();
                String total = def.param("total").toString();
                yield new SumCollectionCheck(collection, field, total);
            }
            case "equals" -> {
                String left = def.param("left").toString();
                String right = def.param("right").toString();
                yield new EqualsCheck(left, right);
            }
            case "distinct" -> {
                List<String> fields = def.paramList("fields").stream().map(Object::toString).toList();
                yield new DistinctCheck(fields);
            }
            case "valid_iban" -> new ValidIbanCheck(def.param("field").toString());
            case "valid_ice" -> new ValidIceCheck(def.param("field").toString());
            default -> throw new IllegalArgumentException("Type de vérification inconnu : " + def.type());
        };
    }
}
