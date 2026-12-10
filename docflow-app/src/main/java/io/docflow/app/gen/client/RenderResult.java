package io.docflow.app.gen.client;

import java.util.Map;

public record RenderResult(
    int sequence,
    byte[] docxBytes,
    byte[] pdfBytes,          // may be null when LibreOffice is unavailable
    Map<String, String> computedValues
) {}
