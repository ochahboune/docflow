package io.docflow.core.gen.check;

public record GenCheckResult(boolean passed, String fieldName, String message) {
    public static GenCheckResult ok(String fieldName) {
        return new GenCheckResult(true, fieldName, null);
    }
    public static GenCheckResult fail(String fieldName, String message) {
        return new GenCheckResult(false, fieldName, message);
    }
}
