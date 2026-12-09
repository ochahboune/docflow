package io.docflow.core.gen.model;

import java.util.List;
import java.util.Map;

public record EvalResult(
    Map<String, Object> values,
    Map<String, List<Map<String, Object>>> computedCollections,
    List<EvalError> errors,
    List<String> changedFields
) {
    public Object value(String fieldName) { return values.get(fieldName); }
}
