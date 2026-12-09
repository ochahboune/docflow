package io.docflow.core.gen.graph;

import io.docflow.core.gen.formula.FormulaNode;
import io.docflow.core.gen.formula.FormulaParser;
import io.docflow.core.gen.model.FieldDef;

import java.util.*;

public final class DependencyGraph {

    public static List<String> topologicalOrder(
        List<FieldDef> formulaFields,
        Set<String> knownFieldNames
    ) {
        Map<String, Set<String>> deps = new LinkedHashMap<>();
        for (FieldDef f : formulaFields) {
            Set<String> d = extractDeps(f.getFormula(), knownFieldNames);
            deps.put(f.getName(), d);
        }

        // Kahn's algorithm
        Map<String, Integer> inDegree = new LinkedHashMap<>();
        Map<String, List<String>> reverseDeps = new LinkedHashMap<>();
        for (String name : deps.keySet()) {
            inDegree.putIfAbsent(name, 0);
            reverseDeps.putIfAbsent(name, new ArrayList<>());
        }
        for (Map.Entry<String, Set<String>> e : deps.entrySet()) {
            for (String dep : e.getValue()) {
                if (deps.containsKey(dep)) {
                    inDegree.merge(e.getKey(), 1, Integer::sum);
                    reverseDeps.computeIfAbsent(dep, k -> new ArrayList<>()).add(e.getKey());
                }
            }
        }

        Queue<String> queue = new ArrayDeque<>();
        for (Map.Entry<String, Integer> e : inDegree.entrySet()) {
            if (e.getValue() == 0) queue.add(e.getKey());
        }

        List<String> order = new ArrayList<>();
        while (!queue.isEmpty()) {
            String n = queue.poll();
            order.add(n);
            for (String dependent : reverseDeps.getOrDefault(n, List.of())) {
                int d = inDegree.merge(dependent, -1, Integer::sum);
                if (d == 0) queue.add(dependent);
            }
        }

        if (order.size() < deps.size()) {
            Set<String> unresolved = new LinkedHashSet<>(deps.keySet());
            unresolved.removeAll(order);
            throw new IllegalArgumentException(
                "Dépendance en cycle détectée entre les champs : " + unresolved);
        }

        return order;
    }

    public static Set<String> affectedBy(String changedField, List<FieldDef> allFields) {
        Map<String, List<String>> reverseDeps = new HashMap<>();
        Set<String> allNames = new HashSet<>();
        for (FieldDef f : allFields) {
            allNames.add(f.getName());
        }
        for (FieldDef f : allFields) {
            if (f.getFormula() == null) continue;
            Set<String> deps = extractDeps(f.getFormula(), allNames);
            for (String dep : deps) {
                reverseDeps.computeIfAbsent(dep, k -> new ArrayList<>()).add(f.getName());
            }
        }

        Set<String> affected = new LinkedHashSet<>();
        Queue<String> queue = new ArrayDeque<>();
        queue.add(changedField);
        while (!queue.isEmpty()) {
            String n = queue.poll();
            for (String dep : reverseDeps.getOrDefault(n, List.of())) {
                if (affected.add(dep)) queue.add(dep);
            }
        }
        return affected;
    }

    private static Set<String> extractDeps(String formula, Set<String> knownFields) {
        if (formula == null || formula.isBlank()) return Set.of();
        try {
            FormulaNode node = FormulaParser.parse(formula);
            Set<String> deps = new LinkedHashSet<>();
            collectRefs(node, deps, knownFields);
            return deps;
        } catch (Exception e) {
            return Set.of();
        }
    }

    private static void collectRefs(FormulaNode node, Set<String> deps, Set<String> knownFields) {
        switch (node) {
            case FormulaNode.FieldRef(var name) -> { if (knownFields.contains(name)) deps.add(name); }
            case FormulaNode.CollectionFieldRef(var coll, var field) -> { if (knownFields.contains(coll)) deps.add(coll); }
            case FormulaNode.BinaryOp(var l, var op, var r) -> { collectRefs(l, deps, knownFields); collectRefs(r, deps, knownFields); }
            case FormulaNode.FunctionCall(var n, var args) -> args.forEach(a -> collectRefs(a, deps, knownFields));
            case FormulaNode.Negate(var inner) -> collectRefs(inner, deps, knownFields);
            case FormulaNode.Literal ignored -> {}
        }
    }
}
