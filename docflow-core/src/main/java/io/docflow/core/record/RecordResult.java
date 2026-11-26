package io.docflow.core.record;

import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.ProcessingPath;
import io.docflow.core.model.RecordStatus;

import java.util.List;
import java.util.Map;

/**
 * Final result for one document: extracted values + all check results + status.
 */
public record RecordResult(
        RecordStatus status,
        ExtractionResult extraction,
        List<CheckResult> checkResults,
        ProcessingPath path,
        Map<String, Object> timings,
        String textSrc              // "text_layer" | "ocr"
) {
    public boolean isAccepted() { return status == RecordStatus.ACCEPTED; }

    public List<CheckResult> failures() {
        return checkResults.stream().filter(c -> !c.passed()).toList();
    }

    /** First failure message, or null. */
    public String firstFailureMessage() {
        return failures().stream().map(CheckResult::message).findFirst().orElse(null);
    }
}
