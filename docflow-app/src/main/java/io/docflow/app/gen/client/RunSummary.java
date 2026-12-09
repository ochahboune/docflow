package io.docflow.app.gen.client;

public record RunSummary(int sequence, String timestamp, boolean allPassed, boolean docxReady) {}
