package io.docflow.core.gen.engine;

import io.docflow.core.gen.check.CheckDispatcher;
import io.docflow.core.gen.check.GenCheck;
import io.docflow.core.gen.check.GenCheckResult;
import io.docflow.core.gen.formula.FormulaEvaluator;
import io.docflow.core.gen.formula.FormulaParser;
import io.docflow.core.gen.graph.DependencyGraph;
import io.docflow.core.gen.model.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

public final class TransformEngine {

    private final TransformLogic logic;
    private final List<String> preCollectionOrder;
    private final List<String> postCollectionOrder;
    private final List<GenCheck> checks;

    private TransformEngine(TransformLogic logic,
                            List<String> preOrder,
                            List<String> postOrder,
                            List<GenCheck> checks) {
        this.logic = logic;
        this.preCollectionOrder = preOrder;
        this.postCollectionOrder = postOrder;
        this.checks = checks;
    }

    public static TransformEngine load(TransformLogic logic) {
        Set<String> collectionNames = new LinkedHashSet<>();
        Set<String> allNames = new LinkedHashSet<>();
        for (FieldDef f : logic.getFields()) {
            allNames.add(f.getName());
            if (f.isCollection()) collectionNames.add(f.getName());
        }

        // Identify all scalar formula fields
        List<FieldDef> allScalarFormulas = new ArrayList<>();
        for (FieldDef f : logic.getFields()) {
            if (f.getSource() != FieldSource.FORMULA) continue;
            if (f.isCollection()) continue;
            allScalarFormulas.add(f);
        }

        // A field directly depends on a collection if its formula uses sum() or count() on it
        // We compute transitively which fields depend on collections
        Set<String> collectionDependentFields = new LinkedHashSet<>();
        // First pass: direct collection dependents (use sum/count or reference a collection name)
        boolean changed = true;
        while (changed) {
            changed = false;
            for (FieldDef f : allScalarFormulas) {
                if (collectionDependentFields.contains(f.getName())) continue;
                String formula = f.getFormula() != null ? f.getFormula() : "";
                // Check if formula directly uses sum() or count(), or references a collection field
                boolean directlyDependent = formula.contains("sum(") || formula.contains("count(");
                if (!directlyDependent) {
                    // Check if it references any collection name as a bare FieldRef
                    for (String colName : collectionNames) {
                        if (formula.contains(colName)) {
                            directlyDependent = true;
                            break;
                        }
                    }
                }
                if (!directlyDependent) {
                    // Check if it depends on any already-known collection-dependent field
                    for (String dep : collectionDependentFields) {
                        if (formula.contains(dep)) {
                            directlyDependent = true;
                            break;
                        }
                    }
                }
                if (directlyDependent) {
                    collectionDependentFields.add(f.getName());
                    changed = true;
                }
            }
        }

        List<FieldDef> preFormulas = new ArrayList<>();
        List<FieldDef> postFormulas = new ArrayList<>();
        for (FieldDef f : allScalarFormulas) {
            if (collectionDependentFields.contains(f.getName())) {
                postFormulas.add(f);
            } else {
                preFormulas.add(f);
            }
        }

        List<String> preOrder = DependencyGraph.topologicalOrder(preFormulas, allNames);
        List<String> postOrder = DependencyGraph.topologicalOrder(postFormulas, allNames);

        List<GenCheck> checks = CheckDispatcher.build(logic.getChecks());
        return new TransformEngine(logic, preOrder, postOrder, checks);
    }

    public EvalResult evaluate(
        Map<String, Object> provided,
        Map<String, List<Map<String, Object>>> collections
    ) {
        Map<String, Object> scalars = new LinkedHashMap<>(provided);
        List<EvalError> errors = new ArrayList<>();

        // Apply defaults for input fields not provided
        for (FieldDef f : logic.getFields()) {
            if (f.getSource() == FieldSource.INPUT
                    && f.getDefaultValue() != null
                    && !scalars.containsKey(f.getName())) {
                scalars.put(f.getName(), parseDefault(f));
            }
        }

        // Pre-collection formula fields
        for (String name : preCollectionOrder) {
            FieldDef f = findField(name);
            if (f == null || f.getFormula() == null) continue;
            try {
                Object val = FormulaEvaluator.eval(FormulaParser.parse(f.getFormula()), scalars, collections);
                scalars.put(name, val);
            } catch (Exception e) {
                errors.add(new EvalError(name, e.getMessage()));
            }
        }

        // Compute collection rows
        Map<String, List<Map<String, Object>>> computedCollections = new LinkedHashMap<>(collections);
        for (FieldDef f : logic.getFields()) {
            if (!f.isCollection()) continue;
            List<Map<String, Object>> rows = computedCollections.getOrDefault(f.getName(), List.of());
            List<Map<String, Object>> computedRows = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                Map<String, Object> rowValues = new LinkedHashMap<>(row);
                for (FieldDef sub : f.getFields()) {
                    if (sub.getSource() == FieldSource.FORMULA && sub.getFormula() != null) {
                        try {
                            Object val = FormulaEvaluator.evalInRow(
                                FormulaParser.parse(sub.getFormula()),
                                rowValues, scalars, computedCollections);
                            rowValues.put(sub.getName(), val);
                        } catch (Exception e) {
                            errors.add(new EvalError(f.getName() + "." + sub.getName(), e.getMessage()));
                        }
                    }
                }
                computedRows.add(Collections.unmodifiableMap(rowValues));
            }
            computedCollections.put(f.getName(), computedRows);
        }

        // Post-collection formula fields
        for (String name : postCollectionOrder) {
            FieldDef f = findField(name);
            if (f == null || f.getFormula() == null) continue;
            try {
                Object val = FormulaEvaluator.eval(FormulaParser.parse(f.getFormula()), scalars, computedCollections);
                scalars.put(name, val);
            } catch (Exception e) {
                errors.add(new EvalError(name, e.getMessage()));
            }
        }

        // Run checks
        for (GenCheck check : checks) {
            try {
                List<GenCheckResult> results = check.evaluate(scalars, computedCollections);
                for (GenCheckResult r : results) {
                    if (!r.passed()) {
                        errors.add(new EvalError(r.fieldName(), r.message()));
                    }
                }
            } catch (Exception e) {
                errors.add(new EvalError(check.id(), e.getMessage()));
            }
        }

        return new EvalResult(Collections.unmodifiableMap(scalars), computedCollections,
                              Collections.unmodifiableList(errors), List.of());
    }

    private FieldDef findField(String name) {
        return logic.getFields().stream().filter(f -> name.equals(f.getName())).findFirst().orElse(null);
    }

    private static Object parseDefault(FieldDef f) {
        String val = f.getDefaultValue();
        return switch (f.getType()) {
            case AMOUNT, PERCENT, NUMBER -> new BigDecimal(val);
            case DATE -> parseLenientDate(val);
            default -> val;
        };
    }

    /** Accepts ISO 8601 ("2026-11-30") or French dd/MM/yyyy ("30/11/2026"). */
    private static LocalDate parseLenientDate(String s) {
        try { return LocalDate.parse(s); } catch (Exception ignored) {}
        try {
            return LocalDate.parse(s, java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        } catch (Exception ignored) {}
        throw new IllegalArgumentException("Date invalide (attendue ISO 8601 ou dd/MM/yyyy) : " + s);
    }
}
