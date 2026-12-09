package io.docflow.core.gen.check;

import java.util.*;
import java.util.regex.Pattern;

public final class ValidIceCheck implements GenCheck {
    private static final Pattern ICE_PATTERN = Pattern.compile("[0-9]{15}");

    private final String field;

    public ValidIceCheck(String field) { this.field = field; }

    @Override public String id() { return "valid_ice:" + field; }

    @Override
    public List<GenCheckResult> evaluate(Map<String, Object> values, Map<String, List<Map<String, Object>>> collections) {
        Object v = values.get(field);
        if (v == null) return List.of(GenCheckResult.fail(field, "Champ absent : " + field));
        String s = v.toString().replaceAll("\\s+", "");
        boolean ok = ICE_PATTERN.matcher(s).matches();
        return List.of(ok
            ? GenCheckResult.ok(field)
            : GenCheckResult.fail(field, "ICE invalide : " + v));
    }
}
