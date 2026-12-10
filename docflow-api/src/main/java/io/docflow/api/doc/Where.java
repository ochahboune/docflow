package io.docflow.api.doc;

/** Where to look relative to a label when calling {@code valueAfter}. */
public enum Where {
    /** Value on the same line, after {@code "label :"} or {@code "label"} + whitespace. */
    SAME_LINE,
    /** Value on the next non-empty line below the label. */
    BELOW
}
