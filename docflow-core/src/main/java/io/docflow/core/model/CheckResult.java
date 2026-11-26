package io.docflow.core.model;

/**
 * Result of evaluating one check against a record.
 * passed=false forces status to REVIEW regardless of other checks.
 */
public record CheckResult(
        String checkId,
        boolean passed,
        String message      // human-readable explanation; non-null when !passed
) {
    public static CheckResult pass(String checkId) {
        return new CheckResult(checkId, true, null);
    }

    public static CheckResult fail(String checkId, String message) {
        return new CheckResult(checkId, false, message);
    }
}
