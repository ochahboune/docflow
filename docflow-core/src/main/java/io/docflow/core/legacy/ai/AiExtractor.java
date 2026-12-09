package io.docflow.core.legacy.ai;

import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.TransformationDefinition;

/**
 * Extracts field values from document text using an AI model.
 * The AI sees only the anonymised text — never raw personal/financial values.
 */
public interface AiExtractor {

    /**
     * Extract fields from the given (already anonymised) document text.
     * @param anonymisedText  document text with all protected values replaced by tokens
     * @param definition      transformation definition (schema, shots, field descriptions)
     * @param modelHint       optional model name to use; null = use configured default
     * @return extraction result with values in the TOKEN space (caller de-anonymises)
     */
    ExtractionResult extract(String anonymisedText,
                             TransformationDefinition definition,
                             String modelHint);
}
