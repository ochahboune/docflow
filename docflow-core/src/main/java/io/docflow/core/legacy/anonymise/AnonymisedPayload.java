package io.docflow.core.legacy.anonymise;

/**
 * A prompt that has passed through the anonymiser and the structural leak check.
 *
 * The package-private constructor ensures this type can only be instantiated by
 * {@link Anonymiser#createPayload(String)}.  Passing a raw {@code String} to any method
 * that expects this type is a compile-time error.
 */
public final class AnonymisedPayload {

    private final String text;

    AnonymisedPayload(String text) {
        this.text = text;
    }

    public String text() {
        return text;
    }
}
