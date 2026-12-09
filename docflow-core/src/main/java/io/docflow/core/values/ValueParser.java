package io.docflow.core.values;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses number and date strings from invoice text into canonical Java types.
 * All amounts use BigDecimal; never double/float.
 * Tolerance constant mirrors the Python prototype: 0.01
 */
public final class ValueParser {

    public static final BigDecimal NUM_TOL = new BigDecimal("0.01");

    private ValueParser() {}

    // ---- number parsing -------------------------------------------------------

    private static final Pattern CURRENCY_SUFFIX =
            Pattern.compile("[\\s]*(DH|MAD|EUR|USD|GBP|TND|XOF)\\s*$", Pattern.CASE_INSENSITIVE);

    private static final Pattern CURRENCY_PREFIX =
            Pattern.compile("^[\\s]*[€$£¥₹₩₪₫]\\s*");

    private static final Pattern NEGATIVE_PREFIX = Pattern.compile("^\\s*-");

    /**
     * Parse a number in any of the supported formats:
     *   European space separator:  "12 300,00"  -> 12300.00
     *   European dot thousands:    "12.300,00"  -> 12300.00
     *   US comma thousands:        "12,300.00"  -> 12300.00
     *   Plain decimal dot:         "1234.56"    -> 1234.56
     *   Plain decimal comma:       "1234,56"    -> 1234.56
     *   Integer:                   "12300"      -> 12300
     *   With currency suffix:      "12 300,00 DH" -> 12300.00
     * Returns null if unparseable.
     */
    public static BigDecimal parseNumber(Object raw) {
        if (raw == null) return null;
        if (raw instanceof BigDecimal bd) return bd;
        if (raw instanceof Integer i) return BigDecimal.valueOf(i);
        if (raw instanceof Long l) return BigDecimal.valueOf(l);
        if (raw instanceof Double d) return BigDecimal.valueOf(d);
        if (raw instanceof Float f) return BigDecimal.valueOf(f);
        if (raw instanceof Number n) return BigDecimal.valueOf(n.doubleValue());

        String s = raw.toString().trim();
        if (s.isEmpty()) return null;

        // strip currency prefix (€, $, £, etc.) before sign detection
        s = CURRENCY_PREFIX.matcher(s).replaceFirst("").trim();

        boolean negative = NEGATIVE_PREFIX.matcher(s).find();
        if (negative) s = s.replaceFirst("^\\s*-\\s*", "");

        // strip currency suffix
        s = CURRENCY_SUFFIX.matcher(s).replaceAll("").trim();
        if (s.isEmpty()) return null;

        String normalized = normalizeNumberString(s);
        if (normalized == null) return null;

        try {
            BigDecimal result = new BigDecimal(normalized);
            return negative ? result.negate() : result;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String normalizeNumberString(String s) {
        // Count commas and dots to disambiguate separators
        long dots   = s.chars().filter(c -> c == '.').count();
        long commas = s.chars().filter(c -> c == ',').count();
        boolean hasSpace = s.contains(" ");

        // Space thousands separator + comma decimal: "12 300,00"
        if (hasSpace && commas == 1) {
            return s.replace(" ", "").replace(",", ".");
        }
        // Space thousands separator, no decimal: "12 300"
        if (hasSpace && commas == 0 && dots == 0) {
            return s.replace(" ", "");
        }
        // European: "12.300,00" -> dot=thousands, comma=decimal
        if (dots >= 1 && commas == 1) {
            int lastDot   = s.lastIndexOf('.');
            int lastComma = s.lastIndexOf(',');
            if (lastComma > lastDot) {
                return s.replace(".", "").replace(",", ".");
            }
        }
        // US: "12,300.00" -> comma=thousands, dot=decimal
        if (commas >= 1 && dots == 1) {
            int lastDot   = s.lastIndexOf('.');
            int lastComma = s.lastIndexOf(',');
            if (lastDot > lastComma) {
                return s.replace(",", "");
            }
        }
        // Plain comma decimal: "1234,56"
        if (commas == 1 && dots == 0) {
            return s.replace(",", ".");
        }
        // Plain dot decimal or plain integer
        if (commas == 0) {
            return s;
        }
        // Multiple commas with no dot: "1,234,567" (US no-decimal)
        if (commas > 1 && dots == 0) {
            return s.replace(",", "");
        }
        return null;
    }

    /** Compare two numbers with NUM_TOL tolerance. */
    public static boolean approxEqual(BigDecimal a, BigDecimal b) {
        if (a == null || b == null) return a == b;
        return a.subtract(b).abs().compareTo(NUM_TOL) <= 0;
    }

    // ---- date parsing ---------------------------------------------------------

    // Output format is always ISO 8601: yyyy-MM-dd
    public static final DateTimeFormatter OUTPUT_DATE_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd");

    // Maps of month names to month numbers (1-12)
    private static final Map<String, Integer> MONTH_NAMES = buildMonthMap();

    private static Map<String, Integer> buildMonthMap() {
        Map<String, Integer> m = new LinkedHashMap<>();
        // English
        m.put("january", 1); m.put("jan", 1);
        m.put("february", 2); m.put("feb", 2);
        m.put("march", 3); m.put("mar", 3);
        m.put("april", 4); m.put("apr", 4);
        m.put("may", 5);
        m.put("june", 6); m.put("jun", 6);
        m.put("july", 7); m.put("jul", 7);
        m.put("august", 8); m.put("aug", 8);
        m.put("september", 9); m.put("sep", 9); m.put("sept", 9);
        m.put("october", 10); m.put("oct", 10);
        m.put("november", 11); m.put("nov", 11);
        m.put("december", 12); m.put("dec", 12);
        // French
        m.put("janvier", 1);
        m.put("février", 2); m.put("fevrier", 2);
        m.put("mars", 3);
        m.put("avril", 4);
        m.put("mai", 5);
        m.put("juin", 6);
        m.put("juillet", 7);
        m.put("août", 8); m.put("aout", 8);
        m.put("septembre", 9);
        m.put("octobre", 10);
        m.put("novembre", 11);
        m.put("décembre", 12); m.put("decembre", 12);
        // Dutch
        m.put("januari", 1);
        m.put("februari", 2);
        m.put("maart", 3);
        m.put("april", 4);
        m.put("mei", 5);
        m.put("juni", 6);
        m.put("juli", 7);
        m.put("augustus", 8);
        m.put("september", 9);
        m.put("oktober", 10);
        m.put("november", 11);
        m.put("december", 12);
        // Arabic transliterations
        m.put("يناير", 1); m.put("فبراير", 2); m.put("مارس", 3);
        m.put("أبريل", 4); m.put("ابريل", 4); m.put("مايو", 5);
        m.put("يونيو", 6); m.put("يوليو", 7); m.put("أغسطس", 8);
        m.put("سبتمبر", 9); m.put("أكتوبر", 10); m.put("نوفمبر", 11);
        m.put("ديسمبر", 12);
        return m;
    }

    private static final List<DateTimeFormatter> NUMERIC_PATTERNS = List.of(
        DateTimeFormatter.ofPattern("dd/MM/yyyy"),
        DateTimeFormatter.ofPattern("dd-MM-yyyy"),
        DateTimeFormatter.ofPattern("dd.MM.yyyy"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd"),
        DateTimeFormatter.ofPattern("MM/dd/yyyy"),
        DateTimeFormatter.ofPattern("d/M/yyyy"),
        DateTimeFormatter.ofPattern("d-M-yyyy"),
        DateTimeFormatter.ofPattern("d.M.yyyy")
    );

    // Pattern: "15 May 2024" or "15 mai 2024"
    private static final Pattern LONG_DATE_PATTERN =
            Pattern.compile("(\\d{1,2})\\s+([\\p{L}]+)\\s+(\\d{4})");

    /**
     * Normalize a date string to DD/MM/YYYY.
     * @param raw the date string as written in the document
     * @return normalized date string, or null if unparseable
     */
    public static String normalizeDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim();

        // Try long-form date with month name
        Matcher lm = LONG_DATE_PATTERN.matcher(s);
        if (lm.find()) {
            int day  = Integer.parseInt(lm.group(1));
            String monthStr = lm.group(2).toLowerCase();
            int year = Integer.parseInt(lm.group(3));
            Integer month = MONTH_NAMES.get(monthStr);
            if (month != null && day >= 1 && day <= 31 && year >= 1900 && year <= 2100) {
                return String.format("%04d-%02d-%02d", year, month, day);
            }
        }

        // Try numeric formats
        for (DateTimeFormatter fmt : NUMERIC_PATTERNS) {
            try {
                LocalDate d = LocalDate.parse(s, fmt);
                return d.format(OUTPUT_DATE_FMT);
            } catch (DateTimeParseException ignored) {}
        }

        return null;
    }

    /**
     * Parse a date string into a LocalDate, or return null.
     */
    public static LocalDate parseDate(String raw) {
        String normalized = normalizeDate(raw);
        if (normalized == null) return null;
        try {
            return LocalDate.parse(normalized, OUTPUT_DATE_FMT);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
