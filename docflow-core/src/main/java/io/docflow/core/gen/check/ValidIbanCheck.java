package io.docflow.core.gen.check;

import java.util.*;
import java.util.regex.Pattern;

public final class ValidIbanCheck implements GenCheck {
    private static final Pattern IBAN_PATTERN = Pattern.compile("[A-Z]{2}[0-9]{2}[A-Z0-9]{1,30}");

    private final String field;

    public ValidIbanCheck(String field) { this.field = field; }

    @Override public String id() { return "valid_iban:" + field; }

    @Override
    public List<GenCheckResult> evaluate(Map<String, Object> values, Map<String, List<Map<String, Object>>> collections) {
        Object v = values.get(field);
        if (v == null) return List.of(GenCheckResult.fail(field, "Champ absent : " + field));
        String s = v.toString().replaceAll("\\s+", "");
        boolean ok = IBAN_PATTERN.matcher(s).matches();
        return List.of(ok
            ? GenCheckResult.ok(field)
            : GenCheckResult.fail(field, "IBAN invalide : " + v));
    }
}
