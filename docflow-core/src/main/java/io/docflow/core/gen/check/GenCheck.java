package io.docflow.core.gen.check;

import java.util.List;
import java.util.Map;

public interface GenCheck {
    String id();
    List<GenCheckResult> evaluate(
        Map<String, Object> values,
        Map<String, List<Map<String, Object>>> collections
    );
}
