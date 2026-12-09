package io.docflow.core.gen.pkg;

import java.util.Map;

public record ExamplePair(
    String name,
    byte[] docABytes,
    String docAExtension,
    Map<String, Object> expectedValues,
    String expectedFailure
) {
    /** Backward-compatible 4-arg constructor — no expected failure. */
    public ExamplePair(String name, byte[] docABytes, String docAExtension,
                       Map<String, Object> expectedValues) {
        this(name, docABytes, docAExtension, expectedValues, null);
    }
}
