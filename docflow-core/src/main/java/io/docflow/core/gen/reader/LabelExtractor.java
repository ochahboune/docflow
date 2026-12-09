package io.docflow.core.gen.reader;

import io.docflow.core.gen.model.FieldType;
import io.docflow.core.values.ValueParser;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Extracts field values from a list of text lines using label-based rules.
 */
public final class LabelExtractor {

    private static final Pattern TWO_PLUS_SPACES = Pattern.compile("\\s{2,}");

    private LabelExtractor() {}

    /**
     * For each ReaderDef with a label, search the lines for the label (case-insensitive),
     * apply the 'where' rule to extract the raw value, parse it into the target type,
     * and put the result in the returned map.
     *
     * If the label appears multiple times, tries each occurrence until one yields a
     * parseable value.
     */
    public static Map<String, Object> extract(List<String> lines, List<ReaderDef> defs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (ReaderDef def : defs) {
            if (def.getLabel() == null || def.getLabel().isBlank()) continue;
            Object value = findValue(lines, def);
            if (value != null) result.put(def.getField(), value);
        }
        return result;
    }

    private static Object findValue(List<String> lines, ReaderDef def) {
        String labelLower = def.getLabel().trim().toLowerCase();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (!containsLabel(line, labelLower)) continue;

            String raw = switch (def.getWhere() != null ? def.getWhere() : ReaderWhere.SAME_LINE) {
                case SAME_LINE -> extractSameLine(line, def.getLabel());
                case NEXT_LINE -> (i + 1 < lines.size()) ? extractFirstToken(lines.get(i + 1)) : null;
                case COLUMN_BELOW -> (i + 1 < lines.size()) ? lines.get(i + 1).trim() : null;
                case BLOCK, TABLE_CELL -> (i + 1 < lines.size()) ? lines.get(i + 1).trim() : null;
            };

            if (raw == null || raw.isBlank()) continue;
            Object parsed = parseValue(raw, def.getType());
            if (parsed != null) return parsed;
        }
        return null;
    }

    /** True if line contains the label text (case-insensitive, as a phrase). */
    private static boolean containsLabel(String line, String labelLower) {
        return line.toLowerCase().contains(labelLower);
    }

    /**
     * Extract value from the same line as the label.
     * - Skip past the label text
     * - Skip any colon and surrounding spaces
     * - Extract text up to the first >=2-space gap
     */
    private static String extractSameLine(String line, String label) {
        int idx = line.toLowerCase().indexOf(label.trim().toLowerCase());
        if (idx < 0) return null;
        String after = line.substring(idx + label.trim().length()).trim();
        // Strip leading colon+spaces
        if (after.startsWith(":")) after = after.substring(1).trim();
        // Cut at >=2 consecutive spaces
        String[] parts = TWO_PLUS_SPACES.split(after, 2);
        return parts.length > 0 ? parts[0].trim() : null;
    }

    /** Extract the first token of a line (cut at >=2 spaces, return full line if no gap). */
    private static String extractFirstToken(String line) {
        if (line == null || line.isBlank()) return null;
        String[] parts = TWO_PLUS_SPACES.split(line.trim(), 2);
        return parts[0].trim();
    }

    private static Object parseValue(String raw, FieldType type) {
        if (raw == null || raw.isBlank()) return null;
        return switch (type) {
            case NUMBER -> {
                BigDecimal bd = ValueParser.parseNumber(raw);
                yield bd;
            }
            case AMOUNT, PERCENT -> {
                BigDecimal bd = ValueParser.parseNumber(raw);
                yield bd != null ? bd.setScale(2, RoundingMode.HALF_UP) : null;
            }
            case DATE -> {
                LocalDate ld = ValueParser.parseDate(raw);
                yield ld != null ? ld.toString() : null;
            }
            default -> raw.trim();
        };
    }
}
