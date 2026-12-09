package io.docflow.core.gen.check;

import java.util.*;

public final class DistinctCheck implements GenCheck {
    private final List<String> fields;

    public DistinctCheck(List<String> fields) { this.fields = fields; }

    @Override public String id() { return "distinct:" + String.join(",", fields); }

    @Override
    public List<GenCheckResult> evaluate(Map<String, Object> values, Map<String, List<Map<String, Object>>> collections) {
        List<Object> seen = new ArrayList<>();
        List<GenCheckResult> results = new ArrayList<>();
        for (String f : fields) {
            Object v = values.get(f);
            if (v == null) {
                results.add(GenCheckResult.fail(f, "Champ absent : " + f));
                continue;
            }
            if (seen.contains(v)) {
                results.add(GenCheckResult.fail(f, "Valeur dupliquée pour " + f + " = " + v));
            } else {
                seen.add(v);
                results.add(GenCheckResult.ok(f));
            }
        }
        return results;
    }
}
