package io.docflow.app.gen.atelier;

import java.util.List;
import java.util.Map;

public record TestReport(
    List<FieldResult> fields,
    Map<String, Object> extractedValues,  // raw from_a extracted values
    boolean allPassed,
    boolean exportEnabled
) {
    public FieldResult fieldResult(String name) {
        return fields.stream().filter(f -> name.equals(f.fieldName())).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Champ non trouvé : " + name));
    }
}
