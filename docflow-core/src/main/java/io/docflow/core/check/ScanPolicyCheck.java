package io.docflow.core.check;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;

/**
 * When SCAN_POLICY=review, any OCR-path document is forced to REVIEW.
 * This check always fails for OCR documents when the policy is "review".
 */
public class ScanPolicyCheck implements Check {

    private final String id;
    private final String policy;  // "review" | "auto"

    public ScanPolicyCheck(String id, String policy) {
        this.id = id;
        this.policy = policy;
    }

    @Override
    public String id() { return id; }

    @Override
    public CheckResult evaluate(ExtractionResult extraction, DocumentText document) {
        if ("review".equalsIgnoreCase(policy)
                && document.source() == DocumentText.TextSource.OCR) {
            return CheckResult.fail(id,
                "scan_policy=review: OCR path documents always require human review");
        }
        return CheckResult.pass(id);
    }
}
