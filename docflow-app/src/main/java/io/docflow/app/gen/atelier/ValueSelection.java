package io.docflow.app.gen.atelier;

/**
 * Server-computed expansion of a click in a document line / table cell.
 * {@code kind} identifies which rule matched ("id", "date", "percent",
 * "amount", "text") and is used by the UI to choose a sensible default
 * source in the follow-up dialog.
 */
public record ValueSelection(
    String value,
    int start,
    int end,
    boolean canExtend,
    boolean canShrink,
    String kind
) {}
