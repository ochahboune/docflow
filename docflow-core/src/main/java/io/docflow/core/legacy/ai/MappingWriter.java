package io.docflow.core.legacy.ai;

import io.docflow.core.mapping.MappingDefinition;
import io.docflow.core.model.TransformationDefinition;

import java.util.List;
import java.util.Map;

/**
 * Generates a supplier mapping from anonymised examples + a transformation definition.
 * Implementations: ClaudeMappingWriter (Claude API), OllamaMappingWriter (local).
 */
public interface MappingWriter {

    /**
     * Generate a mapping from examples.
     * @param anonymisedExamples  list of {text: ..., expected: ...} with tokens
     * @param definition          transformation definition (schema, field descriptions)
     * @return generated mapping, or throws MappingGenerationException on failure
     */
    MappingDefinition generate(
        List<Map<String, Object>> anonymisedExamples,
        TransformationDefinition definition
    ) throws MappingGenerationException;

    /**
     * Refine a mapping for specific failing fields.
     */
    MappingDefinition refine(
        MappingDefinition existing,
        List<String> failingFields,
        List<Map<String, Object>> anonymisedExamples,
        TransformationDefinition definition
    ) throws MappingGenerationException;

    /**
     * Deduce expected field values from source texts and a result document.
     * Returns a map of field-name → expected-value (resolved from source).
     */
    Map<String, Object> deduceExpected(
        List<String> sourceTexts,
        String resultText
    ) throws MappingGenerationException;

    class MappingGenerationException extends Exception {
        public MappingGenerationException(String message) { super(message); }
        public MappingGenerationException(String message, Throwable cause) { super(message, cause); }
    }
}
