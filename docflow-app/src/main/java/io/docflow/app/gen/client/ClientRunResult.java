package io.docflow.app.gen.client;

import java.util.List;
import java.util.Map;

public record ClientRunResult(
    int sequence,
    Map<String, String> computedValues,
    List<Map<String, String>> errors,
    boolean allPassed,
    boolean docxReady,
    boolean pending,
    List<String> previewFields,
    Map<String, String> fieldLabels
) {}
