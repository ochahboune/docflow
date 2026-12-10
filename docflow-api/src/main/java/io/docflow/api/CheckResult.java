package io.docflow.api;

/**
 * Result of one business rule applied to a TargetDto. Produced by
 * {@link Mapping#checks(Object)}; failing results block document
 * generation in the engine and cause CLI {@code docflow run} to exit 2.
 */
public record CheckResult(String name, boolean passed, String message) {

    public static CheckResult pass(String name) { return new CheckResult(name, true, ""); }
    public static CheckResult fail(String name, String message) { return new CheckResult(name, false, message); }
}
