package io.docflow.core.gen.check;

import java.util.*;

public final class RequiredCheck implements GenCheck {
    private final List<String> fields;

    public RequiredCheck(List<String> fields) { this.fields = fields; }

    @Override public String id() { return "required"; }

    @Override
    public List<GenCheckResult> evaluate(Map<String, Object> values, Map<String, List<Map<String, Object>>> collections) {
        List<GenCheckResult> results = new ArrayList<>();
        for (String f : fields) {
            if (values.get(f) == null) {
                results.add(GenCheckResult.fail(f, "Champ obligatoire manquant : " + f));
            } else {
                results.add(GenCheckResult.ok(f));
            }
        }
        return results;
    }
}
