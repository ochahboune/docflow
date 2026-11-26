package io.docflow.core.record;

import io.docflow.core.check.Check;
import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.ProcessingPath;
import io.docflow.core.model.RecordStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs all enabled checks against an extraction result and produces a RecordResult.
 *
 * Safety rule: ACCEPTED only when ALL checks pass.
 * Any single failure -> REVIEW.
 */
public class RecordBuilder {

    private final List<Check> checks;

    public RecordBuilder(List<Check> checks) {
        this.checks = List.copyOf(checks);
    }

    public RecordResult build(ExtractionResult extraction,
                              DocumentText document,
                              ProcessingPath path,
                              Map<String, Object> timings) {
        // A5: a transformation with no checks defined cannot safely accept
        if (checks.isEmpty()) {
            var noCheckResult = CheckResult.fail("system",
                "no checks defined — transformation cannot safely accept documents");
            Map<String, Object> t = new LinkedHashMap<>();
            if (timings != null) t.putAll(timings);
            t.put("evaluated_at", Instant.now().toString());
            return new RecordResult(RecordStatus.REVIEW, extraction, List.of(noCheckResult),
                    path, Map.copyOf(t),
                    document.source() == DocumentText.TextSource.OCR ? "ocr" : "text_layer");
        }

        List<CheckResult> results = new ArrayList<>();
        boolean allPassed = true;

        for (Check check : checks) {
            CheckResult cr;
            try {
                cr = check.evaluate(extraction, document);
            } catch (Exception e) {
                // Check threw an exception — treat as failure (cannot evaluate = fails)
                cr = CheckResult.fail(check.id(),
                    "check threw exception: " + e.getMessage());
            }
            results.add(cr);
            if (!cr.passed()) allPassed = false;
        }

        RecordStatus status = allPassed ? RecordStatus.ACCEPTED : RecordStatus.REVIEW;

        Map<String, Object> t = new LinkedHashMap<>();
        if (timings != null) t.putAll(timings);
        t.put("evaluated_at", Instant.now().toString());

        return new RecordResult(status, extraction, results, path,
                Map.copyOf(t),
                document.source() == DocumentText.TextSource.OCR ? "ocr" : "text_layer");
    }

    /** Convenience: build with empty timings. */
    public RecordResult build(ExtractionResult extraction,
                              DocumentText document,
                              ProcessingPath path) {
        return build(extraction, document, path, Map.of());
    }
}
