package io.docflow.codegen;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Type + format + role inference for a single ({@code tag}, sample-value-in-B) pair.
 * Pure functions, no I/O. Caller may override the inferred role via module.properties.
 */
public final class Inference {

    private Inference() {}

    public enum Role { FROM_SOURCE, INPUT, COMPUTED, SEQUENCE, HIDDEN }

    public record Field(
        String tag,
        String fieldName,          // Java camelCase
        String label,
        String javaType,           // "String" | "int" | "BigDecimal" | "LocalDate" | "YearMonth"
        String format,             // may be empty
        Role role,
        String sequenceFormat,     // only when role == SEQUENCE
        String inputDefault        // only when role == INPUT
    ) {}

    // ── patterns ──────────────────────────────────────────────────────────────

    // A sequence looks like 1-5 UPPERCASE letters, a year, and a number, dash-separated.
    private static final Pattern SEQUENCE =
        Pattern.compile("^([A-Z]{1,6})-(\\d{4})-(\\d{1,10})$");
    private static final Pattern DATE_FR =
        Pattern.compile("^(\\d{2})/(\\d{2})/(\\d{4})$");
    private static final Pattern MONTH_FR =
        Pattern.compile("^(?i)(janvier|f[ée]vrier|mars|avril|mai|juin|juillet|ao[uû]t|"
                      + "septembre|octobre|novembre|d[ée]cembre)\\s+\\d{4}$");
    private static final Pattern PERCENT =
        Pattern.compile("^(\\d{1,3}([,.]\\d+)?)\\s?%$");
    private static final Pattern AMOUNT_FR =
        Pattern.compile("^-?\\d{1,3}(?:[\\s\\u00A0\\u202F]\\d{3})*(?:,\\d+)?$");
    private static final Pattern AMOUNT_EN =
        Pattern.compile("^-?\\d{1,3}(?:,\\d{3})*(?:\\.\\d+)?$");
    private static final Pattern INT =
        Pattern.compile("^-?\\d+$");

    public static Field infer(String tag, String sampleValue, String label,
                              java.util.Properties overrides) {
        String fieldName = tag; // keep snake_case as-is so the Renderer's {{tag}} resolution matches.

        // 1) Role / type from the sample value's shape.
        Role baseRole = Role.COMPUTED;
        String javaType = "String";
        String format = "";
        String seqFmt = "";
        String inputDefault = "";

        Matcher mSeq = SEQUENCE.matcher(sampleValue == null ? "" : sampleValue);
        if (mSeq.matches()) {
            baseRole = Role.SEQUENCE;
            javaType = "String";
            String prefix = mSeq.group(1);
            String numDigits = String.valueOf(mSeq.group(3).length());
            seqFmt = prefix + "-{yyyy}-{seq:" + numDigits + "}";
        } else if (DATE_FR.matcher(sampleValue == null ? "" : sampleValue).matches()) {
            javaType = "String"; format = "dd/MM/yyyy";
            // Dates are usually an editable input (date de facturation).
            baseRole = Role.INPUT; inputDefault = "today";
        } else if (MONTH_FR.matcher(sampleValue == null ? "" : sampleValue).matches()) {
            // YearMonth-friendly but we keep it as a labelled String — "Novembre 2026".
            javaType = "String";
        } else if (PERCENT.matcher(sampleValue == null ? "" : sampleValue).matches()) {
            javaType = "BigDecimal"; format = "#0";
            baseRole = Role.INPUT;
            Matcher mp = PERCENT.matcher(sampleValue);
            if (mp.matches()) inputDefault = mp.group(1).replace(',', '.');
        } else if (AMOUNT_FR.matcher(sampleValue == null ? "" : sampleValue).matches()
                || AMOUNT_EN.matcher(sampleValue == null ? "" : sampleValue).matches()) {
            // Pick decimals from the sample. Treat 0-decimal amounts as integer counts.
            boolean hasFraction = sampleValue.contains(",") || sampleValue.contains(".");
            if (hasFraction) { javaType = "BigDecimal"; format = "#,##0.00"; }
            else             { javaType = "int";        format = "#0"; }
        } else if (INT.matcher(sampleValue == null ? "" : sampleValue).matches()) {
            javaType = "int"; format = "#0";
        }

        // 2) Role refinement from the tag name.
        // "montant_*", "total_*", "*_ht", "*_ttc", "*_tva", "*_en_lettres" → Computed.
        if (baseRole != Role.SEQUENCE && isComputedTag(tag)) baseRole = Role.COMPUTED;
        // Percent-like tag (taux_tva, tva, pourcentage_*) → Input, BigDecimal + "#0",
        // default from the sample.
        if (baseRole != Role.SEQUENCE && isLikelyInputTag(tag, javaType)) {
            baseRole = Role.INPUT;
            javaType = "BigDecimal"; format = "#0";
            if (inputDefault.isEmpty())
                inputDefault = sampleValue != null && !sampleValue.isBlank()
                             ? sampleValue.replaceAll("[^0-9.]", "") : "20";
        }
        // Non-computed, non-sequence, non-input text / numbers → assume from the source doc.
        if (baseRole == Role.COMPUTED && !isComputedTag(tag)) baseRole = Role.FROM_SOURCE;

        // 3) Explicit override via module.properties, e.g.  taux_tva=input,20
        if (overrides != null && overrides.containsKey(tag)) {
            String raw = overrides.getProperty(tag).trim();
            List<String> parts = List.of(raw.split(",", -1));
            String roleName = parts.get(0).trim().toLowerCase();
            switch (roleName) {
                case "from_source", "fromsource" -> baseRole = Role.FROM_SOURCE;
                case "input" -> {
                    baseRole = Role.INPUT;
                    if (parts.size() > 1) inputDefault = parts.get(1).trim();
                }
                case "computed" -> baseRole = Role.COMPUTED;
                case "hidden"   -> baseRole = Role.HIDDEN;
                case "sequence" -> {
                    baseRole = Role.SEQUENCE;
                    if (parts.size() > 1) seqFmt = parts.get(1).trim();
                }
            }
        }
        // 3b) Per-tag type / format / label overrides:
        //   <tag>.type=String      — force the Java type of the record field
        //   <tag>.format=#0.0      — override @Format pattern (empty = none)
        //   <tag>.label=Total HT   — override the UI label when the heuristic
        //                            picks the wrong preceding text (typical in
        //                            totals tables where one row doubles as both
        //                            a label row and a data row).
        String labelOut = label;
        if (overrides != null) {
            String typeOverride = overrides.getProperty(tag + ".type");
            if (typeOverride != null && !typeOverride.isBlank()) javaType = typeOverride.trim();
            String fmtOverride  = overrides.getProperty(tag + ".format");
            if (fmtOverride != null) format = fmtOverride.trim();
            String labelOverride = overrides.getProperty(tag + ".label");
            if (labelOverride != null && !labelOverride.isBlank()) labelOut = labelOverride.trim();
        }

        return new Field(tag, fieldName, labelOut, javaType, format, baseRole, seqFmt, inputDefault);
    }

    private static boolean isComputedTag(String tag) {
        String t = tag.toLowerCase();
        // taux_tva is an INPUT rate, not a computed amount
        if (t.equals("taux_tva") || t.equals("tva")) return false;
        return t.startsWith("montant_") || t.startsWith("total_")
            || t.endsWith("_ht") || t.endsWith("_ttc")
            || t.endsWith("_en_lettres") || t.endsWith("_tva");
    }

    private static boolean isLikelyInputTag(String tag, String javaType) {
        String t = tag.toLowerCase();
        return t.equals("taux_tva") || t.equals("tva") || t.startsWith("pourcentage_");
    }
}
