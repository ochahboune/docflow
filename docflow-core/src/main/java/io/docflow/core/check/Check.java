package io.docflow.core.check;

import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.document.DocumentText;

/**
 * A single deterministic check applied to an extraction result.
 * Safety rule: a check that CANNOT be evaluated must FAIL (not skip).
 */
public interface Check {
    String id();

    CheckResult evaluate(ExtractionResult extraction, DocumentText document);
}
