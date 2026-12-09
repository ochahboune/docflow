package io.docflow.app.gen.client;

import java.util.Map;

public record RenderResult(int sequence, byte[] docxBytes, Map<String, String> computedValues) {}
