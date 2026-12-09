package io.docflow.core.gen.reader;

import java.util.List;
import java.util.Map;

public record ReadResult(
    Map<String, Object> scalars,
    Map<String, List<Map<String, Object>>> collections
) {}
