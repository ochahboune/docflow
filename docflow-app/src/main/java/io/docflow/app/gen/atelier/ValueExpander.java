package io.docflow.app.gen.atelier;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Phase 2e — turns a click (lineText + character offset) into a whole-value
 * selection by matching patterns in priority order:
 * <ol>
 *   <li>{@code id} — {@code [A-Z]{2,}-\d{4}-\d+}</li>
 *   <li>{@code date} — ISO 8601 or dd/MM/yyyy / dd-MM-yyyy / dd.MM.yyyy</li>
 *   <li>{@code percent} — number optionally followed by whitespace and %</li>
 *   <li>{@code amount} — number with space/NBSP/narrow-NBSP/comma/dot thousand
 *       separators and optional comma or dot decimal. A leading dash or slash
 *       disqualifies the match so digits inside IDs or dates aren't stolen.</li>
 *   <li>{@code text} — everything after {@code "Label :"} on the line, or
 *       from the click position to the end of line if no colon.</li>
 * </ol>
 * The caller uses the returned {@code start}/{@code end} to drive the +/-
 * buttons via {@link #adjust}.
 */
public final class ValueExpander {

    private ValueExpander() {}

    private static final Pattern ID = Pattern.compile("[A-Z]{2,}-\\d{4}-\\d+");

    // dd/MM/yyyy or dd-MM-yyyy or dd.MM.yyyy or yyyy-MM-dd
    private static final Pattern DATE = Pattern.compile(
        "\\d{4}-\\d{2}-\\d{2}|\\d{1,2}[/\\-.]\\d{1,2}[/\\-.]\\d{2,4}");

    // Number optionally followed by whitespace (incl. NBSP variants) and "%".
    private static final Pattern PERCENT = Pattern.compile(
        "\\d+(?:[.,]\\d+)?[\\s\\u00A0\\u202F]*%");

    // Amount: digits with thousand separators (space/NBSP/narrow-NBSP/comma/dot)
    // OR a plain decimal. Bare integers (no separator, no decimal) are handled
    // by the NUMBER pattern below so the renderer doesn't inject fr-MA
    // thousand separators into values the user typed as "3000".
    private static final Pattern AMOUNT = Pattern.compile(
        "(?<![A-Za-z\\-/])\\d{1,3}(?:[\\s\\u00A0\\u202F.,]\\d{3})+(?:[.,]\\d+)?"      // grouped: 68 400,00 / 2,500.00
        + "|(?<![A-Za-z\\-/])\\d+[.,]\\d+"                                             // plain decimal: 57000.00
    );

    // Plain integer with no thousand separator and no decimal. Can't start after
    // a letter/dash/slash (don't steal digits from IDs or dates); can't end
    // before a dash/slash or a trailing "%".
    private static final Pattern NUMBER = Pattern.compile(
        "(?<![A-Za-z\\-/])\\d+(?![\\-/])(?![\\s\\u00A0\\u202F]*%)"
    );

    public static ValueSelection expandAt(String lineText, int offset) {
        String line = lineText != null ? lineText : "";
        if (offset < 0) offset = 0;
        if (offset > line.length()) offset = line.length();

        // Priority order: ID > date > percent > amount > text fallback
        for (var entry : List.of(
                new Rule(ID, "id"),
                new Rule(DATE, "date"),
                new Rule(PERCENT, "percent"),
                new Rule(AMOUNT, "amount"),
                new Rule(NUMBER, "number"))) {
            Matcher m = entry.pattern.matcher(line);
            while (m.find()) {
                if (m.start() <= offset && offset < m.end()) {
                    return new ValueSelection(m.group(), m.start(), m.end(),
                        /* canExtend */ m.end() < line.length(),
                        /* canShrink */ trimTokens(line.substring(m.start(), m.end())) > 1,
                        entry.kind);
                }
            }
        }
        // Text fallback: strip "Label :" prefix if a colon appears on the line
        int colon = line.indexOf(':');
        int start;
        if (colon >= 0 && colon < line.length() - 1) {
            start = colon + 1;
        } else {
            start = offset;
        }
        while (start < line.length() && Character.isWhitespace(line.charAt(start))) start++;
        int end = line.length();
        while (end > start && Character.isWhitespace(line.charAt(end - 1))) end--;
        String value = start < end ? line.substring(start, end) : "";
        return new ValueSelection(value, start, end,
            /* canExtend */ false,
            /* canShrink */ trimTokens(value) > 1,
            "text");
    }

    /** @param action {@code "extend"} to add one whitespace-separated token to
     *  the right, {@code "shrink"} to drop one from the right. */
    public static ValueSelection adjust(String lineText, int start, int end, String action) {
        String line = lineText != null ? lineText : "";
        start = Math.max(0, Math.min(start, line.length()));
        end   = Math.max(start, Math.min(end, line.length()));
        return switch (action == null ? "" : action) {
            case "extend" -> {
                int cursor = end;
                while (cursor < line.length() && Character.isWhitespace(line.charAt(cursor))) cursor++;
                while (cursor < line.length() && !Character.isWhitespace(line.charAt(cursor))) cursor++;
                if (cursor == end) yield at(line, start, end); // nothing more
                yield new ValueSelection(line.substring(start, cursor), start, cursor,
                    cursor < line.length(), true, "extended");
            }
            case "shrink" -> {
                int cursor = end;
                while (cursor > start && Character.isWhitespace(line.charAt(cursor - 1))) cursor--;
                while (cursor > start && !Character.isWhitespace(line.charAt(cursor - 1))) cursor--;
                while (cursor > start && Character.isWhitespace(line.charAt(cursor - 1))) cursor--;
                if (cursor <= start) yield at(line, start, end); // nothing to shrink
                yield new ValueSelection(line.substring(start, cursor), start, cursor,
                    true, trimTokens(line.substring(start, cursor)) > 1, "shrunk");
            }
            default -> at(line, start, end);
        };
    }

    private static ValueSelection at(String line, int start, int end) {
        String v = line.substring(start, end);
        return new ValueSelection(v, start, end,
            end < line.length(), trimTokens(v) > 1, "fixed");
    }

    private static int trimTokens(String s) {
        if (s == null || s.isBlank()) return 0;
        return s.trim().split("\\s+").length;
    }

    private record Rule(Pattern pattern, String kind) {}
}
