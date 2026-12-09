package io.docflow.core.legacy.anonymise;

import java.util.*;
import java.util.regex.*;

/**
 * Two-phase PII anonymiser for the mapping generation flow.
 *
 * Phase 1 (value-driven): extracts key:value pairs from the result document, adds
 *   text values (company names, person names, addresses) to known-names, then runs
 *   the base {@link Anonymiser} which handles all structural patterns
 *   (IBAN, VAT, ICE, EMAIL, URL, PHONE, DATE, AMOUNT).
 *
 * Phase 2 (PII sweep): catches identifiers not covered by structural patterns:
 *   BIC/SWIFT codes, company legal names (B.V., SARL, GmbH…), NL postcodes,
 *   and mixed-alphanumeric serial numbers (≥8 chars, letters AND digits).
 *
 * Usage in deduceExpected():
 * <pre>
 *   Set&lt;String&gt; known = MappingAnonymiser.extractResultValues(resultText);
 *   AnonymisedText anon = MappingAnonymiser.anonymisePii(combined, known);
 * </pre>
 */
public class MappingAnonymiser {

    // ── Phase-2 PII patterns (applied AFTER base Anonymiser) ─────────────────

    // BIC/SWIFT: 4-char bank + 2-char country + 2-char location + optional 3-char branch
    private static final Pattern BIC = Pattern.compile(
        "\\b[A-Z]{4}[A-Z]{2}[A-Z0-9]{2}(?:[A-Z0-9]{3})?\\b");

    // Company names followed by a legal suffix
    private static final Pattern COMPANY = Pattern.compile(
        "\\b[\\p{Lu}][\\p{L}\\p{N}\\-]{1,25}" +
        "(?:\\s+[\\p{L}\\p{N}\\-]{1,25}){0,4}" +
        "\\s+" +
        "(?:B\\.?V\\.?|N\\.?V\\.?|SARL|GmbH|Ltd\\.?|LLC|BVBA|SAS|Inc\\.?|SA(?=\\s|[,;.!?\\n]|$)|BV(?=\\s|[,;.!?\\n]|$)|NV(?=\\s|[,;.!?\\n]|$)|PLC(?=\\s|[,;.!?\\n]|$))" +
        "(?=\\s|[,;.!?\\n]|$)",
        Pattern.UNICODE_CHARACTER_CLASS);

    // Dutch postcodes: 4 digits + at least one space + 2 uppercase letters
    private static final Pattern NL_POSTCODE = Pattern.compile("\\b\\d{4}\\s+[A-Z]{2}\\b");

    // Mixed alnum serial codes: ≥8 chars, uppercase A-Z and 0-9 only, must have both letters AND digits
    private static final Pattern SERIAL = Pattern.compile(
        "\\b(?=[A-Z][A-Z0-9]{7,}\\b)(?=[A-Z0-9]*[A-Z][A-Z0-9]*)(?=[A-Z0-9]*\\d)[A-Z0-9]{8,}\\b");

    private static final List<Map.Entry<Pattern, String>> PHASE2_PATTERNS = List.of(
        Map.entry(BIC,         "ID"),
        Map.entry(COMPANY,     "NAME"),
        Map.entry(NL_POSTCODE, "ID"),
        Map.entry(SERIAL,      "ID")
    );

    // ── Structural filter patterns (for extractResultValues) ─────────────────
    // Mirror of base Anonymiser's patterns — used only to decide what NOT to add to knownNames
    private static final Pattern F_IBAN  = Pattern.compile("\\b[A-Z]{2}\\d{2}[A-Z0-9]{11,27}\\b");
    private static final Pattern F_ICE   = Pattern.compile("\\b\\d{15}\\b");
    private static final Pattern F_VAT   = Pattern.compile(
        "\\b(?:NL\\d{9}B\\d{2}|BE\\d{10}|FR\\d{11}|DE\\d{9}|GB\\d{9})\\b",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern F_URL   = Pattern.compile(
        "(?:https?://|www\\.)[a-zA-Z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]+",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern F_EMAIL = Pattern.compile(
        "[a-zA-Z0-9._%+\\-]+@[a-zA-Z0-9.\\-]+\\.[a-zA-Z]{2,}");
    private static final Pattern F_DATE  = Pattern.compile(
        "\\b(?:\\d{1,2}[/\\-.\\s]\\d{1,2}[/\\-.]\\d{2,4}" +
        "|\\d{4}[/\\-.]\\d{1,2}[/\\-.]\\d{1,2}" +
        "|\\d{1,2}\\s+\\w{3,10}\\s+\\d{4})\\b",
        Pattern.CASE_INSENSITIVE);
    // Amount: decimal or thousands-sep (matches the same logic as the fixed Anonymiser.AMOUNT)
    private static final Pattern F_AMOUNT = Pattern.compile(
        "(?<![\\w])-?(?:" +
            "[1-9]\\d{0,2}(?:[.,\\s]\\d{3})+(?:[.,]\\d{1,4})?" +
            "|[1-9]\\d*[.,]\\d{1,4}" +
            "|[1-9]\\d{0,9}(?=\\s*(?:DH|MAD|EUR|USD|GBP|TND)\\b)" +
        ")(?:\\s*(?:DH|MAD|EUR|USD|GBP|TND)\\b)?",
        Pattern.CASE_INSENSITIVE);

    // ── State ─────────────────────────────────────────────────────────────────

    private final Set<String> knownNames;

    public MappingAnonymiser(Set<String> knownNames) {
        this.knownNames = knownNames != null ? new LinkedHashSet<>(knownNames) : Set.of();
    }

    public MappingAnonymiser() { this(Set.of()); }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Phase 1 (base Anonymiser with knownNames) + Phase 2 (additional PII patterns).
     */
    public AnonymisedText anonymise(String text) {
        AnonymisedText phase1 = new Anonymiser(knownNames).anonymise(text);
        Map<String, String> tokenMap = new LinkedHashMap<>(phase1.tokenMap());
        Map<String, Integer> counters = buildCounters(tokenMap);
        String result = singlePassPhase2(phase1.text(), tokenMap, counters);
        return new AnonymisedText(result, Map.copyOf(tokenMap));
    }

    /**
     * Extract text values from key:value lines of a structured result document.
     * Structural identifiers (IBAN, dates, amounts, etc.) are excluded because they
     * are handled by the base Anonymiser's pattern matching and must retain their typed
     * token (IBAN_n, DATE_n, AMOUNT_n), not be downgraded to NAME_n.
     */
    public static Set<String> extractResultValues(String resultText) {
        Set<String> values = new LinkedHashSet<>();
        for (String line : resultText.split("\\n")) {
            String val = extractLineValue(line);
            if (val != null && val.length() >= 3 && !isStructuralValue(val)) {
                values.add(val);
            }
        }
        return values;
    }

    /**
     * Extract field names from the first (header) line of a CSV result document.
     * Returns an empty list if the first line does not look like a CSV header.
     */
    public static List<String> extractTargetFieldNames(String resultText) {
        if (resultText == null || resultText.isBlank()) return List.of();
        String firstLine = resultText.split("\\n", 2)[0].trim();
        if (!firstLine.contains(",")) return List.of();
        String[] parts = firstLine.split(",");
        List<String> names = new java.util.ArrayList<>();
        for (String p : parts) {
            String name = p.trim();
            if (name.matches("[a-zA-Z][a-zA-Z0-9_]*")) names.add(name);
        }
        return names.size() == parts.length ? names : List.of();
    }

    /**
     * Strip the CSV header row from a result text if present.
     * Returns the text unchanged if no header is detected.
     */
    public static String stripCsvHeader(String resultText) {
        if (resultText == null) return "";
        String[] lines = resultText.split("\\n", 2);
        if (lines.length < 2) return resultText;
        String firstLine = lines[0].trim();
        if (firstLine.contains(",") && firstLine.matches("[a-zA-Z][a-zA-Z0-9_,]*")) {
            return lines[1];
        }
        return resultText;
    }

    /** Anonymise without any pre-known names (Phase 1 + Phase 2). */
    public static AnonymisedText anonymisePii(String text) {
        return new MappingAnonymiser(Set.of()).anonymise(text);
    }

    /** Anonymise with pre-known names extracted from the result document (Phase 1 + Phase 2). */
    public static AnonymisedText anonymisePii(String text, Set<String> knownNames) {
        return new MappingAnonymiser(knownNames).anonymise(text);
    }

    // ── Phase-2 single-pass replace ───────────────────────────────────────────

    private String singlePassPhase2(String text,
                                     Map<String, String> tokenMap,
                                     Map<String, Integer> counters) {
        StringBuilder sb = new StringBuilder();
        int pos = 0;
        while (pos < text.length()) {
            int bestStart = text.length();
            int bestEnd   = text.length();
            String bestType  = null;
            String bestMatch = null;

            for (var entry : PHASE2_PATTERNS) {
                Matcher m = entry.getKey().matcher(text);
                m.region(pos, text.length());
                if (m.find() && m.start() < bestStart) {
                    bestStart = m.start();
                    bestEnd   = m.end();
                    bestType  = entry.getValue();
                    bestMatch = m.group();
                }
            }

            if (bestMatch == null) {
                sb.append(text, pos, text.length());
                break;
            }
            sb.append(text, pos, bestStart);
            sb.append(getOrCreate(tokenMap, counters, bestType, bestMatch));
            pos = bestEnd;
        }
        return sb.toString();
    }

    private static String getOrCreate(Map<String, String> tokenMap,
                                       Map<String, Integer> counters,
                                       String type, String original) {
        for (var e : tokenMap.entrySet()) {
            if (original.equals(e.getValue())) return e.getKey();
        }
        int n = counters.merge(type, 1, Integer::sum);
        String token = type + "_" + n;
        tokenMap.put(token, original);
        return token;
    }

    private static Map<String, Integer> buildCounters(Map<String, String> tokenMap) {
        Map<String, Integer> counters = new LinkedHashMap<>();
        for (String token : tokenMap.keySet()) {
            int under = token.lastIndexOf('_');
            if (under > 0) {
                try {
                    String type = token.substring(0, under);
                    int n = Integer.parseInt(token.substring(under + 1));
                    counters.merge(type, n, Math::max);
                } catch (NumberFormatException ignored) { }
            }
        }
        return counters;
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private static String extractLineValue(String line) {
        line = line.trim();
        if (line.isEmpty()) return null;
        int colonIdx = line.indexOf(':');
        if (colonIdx >= 0 && colonIdx < line.length() - 1) {
            String val = line.substring(colonIdx + 1).trim();
            return val.isEmpty() ? null : val;
        }
        return line;
    }

    private static boolean isStructuralValue(String val) {
        return F_IBAN.matcher(val).find()
            || F_ICE.matcher(val).find()
            || F_VAT.matcher(val).find()
            || F_URL.matcher(val).find()
            || F_EMAIL.matcher(val).find()
            || F_DATE.matcher(val).find()
            || F_AMOUNT.matcher(val).find();
    }
}
