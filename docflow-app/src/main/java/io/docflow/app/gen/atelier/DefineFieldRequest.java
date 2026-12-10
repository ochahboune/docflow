package io.docflow.app.gen.atelier;

/**
 * Payload for POST /atelier/define-field — the explicit-source dialog from Phase 2f.
 *
 * <p>The frontend must pass {@code source} as one of: {@code from_a}, {@code formula},
 * {@code input}, {@code sequence}. The dialog never infers the source — the user chose it.</p>
 *
 * <ul>
 *   <li>{@code from_a}: optional {@code docALineText} — the line in A whose label gives
 *       the reader label. If null, {@code defineField} falls back to searching A for the
 *       clicked value automatically (so the test harness doesn't need an A click first).</li>
 *   <li>{@code formula}: {@code formula} holds the expression.</li>
 *   <li>{@code input}: {@code defaultValue} is the pre-filled value (= the B value).</li>
 *   <li>{@code sequence}: {@code format} is the detected format string.</li>
 * </ul>
 */
public record DefineFieldRequest(
    String fieldName,
    String source,          // "from_a" | "formula" | "input" | "sequence"
    String clickedValue,    // the value chosen in B (what the user clicked)
    String typeHint,        // "amount" | "id" | "date" | "percent" | "text" | "number" (optional)
    String docALineText,    // from_a only — null to auto-match
    String formula,         // formula only
    String defaultValue,    // input only
    String format           // sequence only
) {}
