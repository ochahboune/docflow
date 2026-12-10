package io.docflow.api.doc;

import io.docflow.api.parse.Dates;
import io.docflow.api.parse.Numbers;
import io.docflow.api.parse.YearMonths;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Read-only view over a source document A (DOCX or PDF). Produced by
 * {@link io.docflow.api.read.DocxReader} / {@link io.docflow.api.read.PdfReader}
 * and passed to {@link io.docflow.api.Mapping#read}.
 *
 * <p>Immutable, plain-Java, no Spring. Use the helpers to pluck values out
 * of A inside your Mapping.</p>
 */
public interface SourceDocument {

    /** Every text line in reading order (paragraphs for DOCX, visual lines for PDF). */
    List<String> allLines();

    /** Every table (DOCX only). */
    List<Table> allTables();

    /** The locale assumed for number/date parsing (defaults to fr-MA). */
    Locale locale();

    // ── label lookup ──────────────────────────────────────────────────────────

    /** Equivalent to {@code valueAfter(label, SAME_LINE)}. */
    default Optional<String> valueAfter(String label) {
        return valueAfter(label, Where.SAME_LINE);
    }

    /**
     * Returns the value after {@code "label"} according to {@link Where}.
     * <ul>
     *   <li>{@link Where#SAME_LINE}: {@code "Nombre de jours : 19"} → {@code "19"}.</li>
     *   <li>{@link Where#BELOW}: the next non-empty line below the label line.</li>
     * </ul>
     * Case-insensitive match on the label.
     */
    default Optional<String> valueAfter(String label, Where where) {
        String needle = label.trim().toLowerCase(locale());
        List<String> lines = allLines();
        for (int i = 0; i < lines.size(); i++) {
            String ln = lines.get(i);
            String lower = ln.toLowerCase(locale());
            int idx = lower.indexOf(needle);
            if (idx < 0) continue;
            if (where == Where.SAME_LINE) {
                int rest = idx + needle.length();
                while (rest < ln.length()
                       && (Character.isWhitespace(ln.charAt(rest)) || ln.charAt(rest) == ':')) rest++;
                if (rest < ln.length()) return Optional.of(ln.substring(rest).trim());
            }
            for (int j = i + 1; j < lines.size(); j++) {
                String next = lines.get(j).trim();
                if (!next.isEmpty()) return Optional.of(next);
            }
            return Optional.empty();
        }
        return Optional.empty();
    }

    // ── table access ──────────────────────────────────────────────────────────

    /** Cell at (table, row, col) — 0-indexed. */
    default Optional<String> cell(int table, int row, int col) {
        if (table < 0 || table >= allTables().size()) return Optional.empty();
        Table t = allTables().get(table);
        if (row < 0 || row >= t.rows().size()) return Optional.empty();
        List<String> r = t.rows().get(row);
        if (col < 0 || col >= r.size()) return Optional.empty();
        return Optional.of(r.get(col));
    }

    /**
     * Cell at the intersection of the row whose first cell starts with
     * {@code rowLabel} and the column whose HEADER cell equals {@code colLabel}.
     * Header row is row 0. Case-insensitive.
     */
    default Optional<String> cell(int table, String rowLabel, String colLabel) {
        if (table < 0 || table >= allTables().size()) return Optional.empty();
        Table t = allTables().get(table);
        if (t.rows().isEmpty()) return Optional.empty();
        List<String> header = t.rows().get(0);
        int col = -1;
        for (int c = 0; c < header.size(); c++) {
            if (header.get(c).trim().equalsIgnoreCase(colLabel.trim())) { col = c; break; }
        }
        if (col < 0) return Optional.empty();
        for (int r = 1; r < t.rows().size(); r++) {
            List<String> row = t.rows().get(r);
            if (!row.isEmpty() && row.get(0).trim().toLowerCase(locale())
                    .startsWith(rowLabel.trim().toLowerCase(locale()))) {
                return col < row.size() ? Optional.of(row.get(col)) : Optional.empty();
            }
        }
        return Optional.empty();
    }

    // ── parse-and-extract helpers ────────────────────────────────────────────

    /** First number found inside {@code text} (handles {@code "...de 17JH..."}, {@code "2,500.00"}). */
    default BigDecimal numberIn(String text) {
        if (text == null) return null;
        Pattern p = Pattern.compile("\\d[\\d\\s\\u00A0\\u202F.,]*\\d|\\d");
        Matcher m = p.matcher(text);
        if (!m.find()) return null;
        return Numbers.parse(m.group(), locale());
    }

    /** First date found inside {@code text}. */
    default Optional<LocalDate> dateIn(String text) { return Dates.findFirst(text, locale()); }

    /** First year-month found inside {@code text} (e.g. {@code "Novembre 2026"}). */
    default Optional<YearMonth> yearMonthIn(String text) { return YearMonths.findFirst(text, locale()); }
}
