package io.docflow.core.legacy.anonymise;

import io.docflow.core.values.ValueParser;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.*;
import java.util.stream.Collectors;

/**
 * Whitelist-based anonymiser: KEEP only whitelisted content (label words, invoice
 * dictionary, structural token placeholders, percentages, small integers ≤ 3 digits,
 * and punctuation); replace EVERYTHING ELSE with typed tokens.
 *
 * Token types:
 *   IBAN_n  — bank account numbers
 *   VAT_n   — VAT / tax registration numbers
 *   DATE_n{hint}  — date strings (structural pass, with format hint)
 *   AMOUNT_n{hint} — monetary amounts (structural pass, with format hint)
 *   URL_n   — URLs
 *   NUM_n{hint}   — large numeric sequences not covered by structural patterns
 *   TEXT_n  — any other non-whitelisted word
 *
 * Same original value → same token (content-addressed).
 *
 * Usage: create one instance per "session" (a set of related texts that must share
 * token numbering), then call {@link #anonymise(String)} for each text.
 */
public class WhitelistAnonymiser {

    // ── Invoice dictionary ────────────────────────────────────────────────────
    private static final Set<String> DICT = Set.of(
        // Dutch key invoice terms
        "factuur", "factuurnummer", "factuurdatum", "klantnummer",
        "ordernummer", "orderdatum", "leverancier", "klant", "artikel",
        "aantal", "prijs", "stuk", "subtotaal", "totaal",
        "exclusief", "inclusief", "btw", "incl",
        "iban", "bic", "serienummer", "thuiskopieheffing",
        "nederland", "kvk",
        // French key invoice terms
        "facture", "fournisseur", "tva", "client", "montant",
        // English
        "invoice", "total", "date", "reference"
    );

    // ── Structural patterns (applied before word-whitelist) ───────────────────

    private static final Pattern IBAN_PAT = Pattern.compile(
        "\\b[A-Z]{2}\\d{2}[A-Z0-9]{11,27}\\b");

    private static final Pattern VAT_PAT = Pattern.compile(
        "\\b(?:NL\\d{9}B\\d{2}|BE\\d{10}|FR\\d{11}|DE\\d{9}|GB\\d{9})\\b",
        Pattern.CASE_INSENSITIVE);

    private static final Pattern URL_PAT = Pattern.compile(
        "(?:https?://|www\\.)[a-zA-Z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]+",
        Pattern.CASE_INSENSITIVE);

    // Date: numeric (dd/mm/yyyy, yyyy-mm-dd) or long-form (19 april 2014)
    private static final Pattern DATE_PAT = Pattern.compile(
        "\\b(?:\\d{1,2}[/\\-.]\\d{1,2}[/\\-.]\\d{2,4}" +
        "|\\d{4}[/\\-.]\\d{1,2}[/\\-.]\\d{1,2}" +
        "|\\d{1,2}\\s+[\\p{L}]{3,}\\s+\\d{4})\\b",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

    // Amount: € 399,00 | €3.50 | 593,36 | 1.234,56
    private static final Pattern AMOUNT_PAT = Pattern.compile(
        "[€$£¥]\\s*\\d+[.,]\\d{1,4}" +         // € 399,00 / €3.50
        "|\\b\\d{1,3}(?:[.,]\\d{3})+[.,]\\d{2}\\b" + // 1.234,56 (\b prevents match inside DATE_n)
        "|\\b\\d+[.,]\\d{2}\\b",                // 593,36
        Pattern.CASE_INSENSITIVE);

    private static final List<Map.Entry<Pattern, String>> STRUCTURAL_PATTERNS = List.of(
        Map.entry(IBAN_PAT,   "IBAN"),
        Map.entry(VAT_PAT,    "VAT"),
        Map.entry(URL_PAT,    "URL"),
        Map.entry(DATE_PAT,   "DATE"),
        Map.entry(AMOUNT_PAT, "AMOUNT")
    );

    // ── Whitelist helpers ─────────────────────────────────────────────────────

    // Matches already-replaced token placeholders (with optional format hint) — keep them unchanged
    private static final Pattern PLACEHOLDER_PAT = Pattern.compile(
        "(?:IBAN|VAT|DATE|AMOUNT|URL|TEXT|NUM)_\\d+(?:\\{[^}]*\\})?");

    // Percentage: "21%"
    private static final Pattern PCT_PAT = Pattern.compile("^\\d{1,3}%$");

    // Small integer: 1–3 digits
    private static final Pattern SMALL_INT_PAT = Pattern.compile("^\\d{1,3}$");

    // All-punctuation (non-letter non-digit): kept unchanged
    private static final Pattern ALL_PUNCT_PAT = Pattern.compile(
        "^[^\\p{L}\\p{N}]+$", Pattern.UNICODE_CHARACTER_CLASS);

    // ── Format-hint patterns ──────────────────────────────────────────────────

    private static final Pattern DUTCH_MONTH_PAT = Pattern.compile(
        "\\b(?:januari|februari|maart|april|mei|juni|juli|augustus|" +
        "september|oktober|november|december)\\b",
        Pattern.CASE_INSENSITIVE);

    private static final Pattern FRENCH_MONTH_PAT = Pattern.compile(
        "\\b(?:janvier|f[eé]vrier|mars|avril|mai|juin|juillet|ao[uû]t|" +
        "septembre|octobre|novembre|d[eé]cembre)\\b",
        Pattern.CASE_INSENSITIVE);

    // ── Session state ─────────────────────────────────────────────────────────

    private final Set<String> labelWords;
    private final Map<String, String> tokenToOriginal = new LinkedHashMap<>();
    private final Map<String, String> originalToToken = new LinkedHashMap<>();
    private final Map<String, Integer> typeCounters   = new LinkedHashMap<>();

    // ── Constructors ──────────────────────────────────────────────────────────

    /**
     * Create a session that knows about label words from ALL texts up front.
     * Pass all source texts + result text so labels are consistent.
     */
    public WhitelistAnonymiser(List<String> texts) {
        this.labelWords = texts.stream()
            .flatMap(t -> extractLabelWords(t).stream())
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public WhitelistAnonymiser(String text) {
        this(List.of(text));
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Anonymise one text.  Shared state ensures the same original value → same token
     * across all texts anonymised with the same session instance.
     */
    public AnonymisedText anonymise(String text) {
        String s = applyStructural(text);
        s = applyWordWhitelist(s);
        return new AnonymisedText(s, Map.copyOf(tokenToOriginal));
    }

    /** Complete token map built so far (TOKEN_n → original value). */
    public Map<String, String> getTokenMap() {
        return Map.copyOf(tokenToOriginal);
    }

    // ── Structural pass ───────────────────────────────────────────────────────

    private String applyStructural(String text) {
        for (var entry : STRUCTURAL_PATTERNS) {
            Pattern pat  = entry.getKey();
            String  type = entry.getValue();
            Matcher m    = pat.matcher(text);
            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                String token = getOrCreate(type, m.group());
                m.appendReplacement(sb, Matcher.quoteReplacement(token));
            }
            m.appendTail(sb);
            text = sb.toString();
        }
        return text;
    }

    // ── Word-whitelist pass ───────────────────────────────────────────────────

    private String applyWordWhitelist(String text) {
        // Tokenizer: match placeholder tokens (with optional hints) FIRST so they are
        // not split by whitespace or comma rules; then commas, whitespace, then words.
        Pattern tokenizer = Pattern.compile(
            "((?:IBAN|VAT|DATE|AMOUNT|URL|TEXT|NUM)_\\d+(?:\\{[^}]*\\})?)" +
            "|([^,\\s]+)" +
            "|(,)" +
            "|(\\s+)");
        Matcher m = tokenizer.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String placeholder = m.group(1);
            String word  = m.group(2);
            String comma = m.group(3);
            String ws    = m.group(4);
            if (ws != null) {
                sb.append(ws);
            } else if (comma != null) {
                sb.append(',');
            } else if (placeholder != null) {
                sb.append(placeholder);
            } else if (isKept(word)) {
                sb.append(word);
            } else {
                String type = isLongNumeric(word) ? "NUM" : "TEXT";
                sb.append(getOrCreate(type, word));
            }
        }
        return sb.toString();
    }

    private boolean isKept(String word) {
        // Already-replaced token placeholder (with or without hint)
        if (PLACEHOLDER_PAT.matcher(word).find()) return true;
        // All punctuation / symbols
        if (ALL_PUNCT_PAT.matcher(word).matches()) return true;
        // Percentage: "21%"
        if (PCT_PAT.matcher(word).matches()) return true;
        // Small integer: 1–3 digits
        if (SMALL_INT_PAT.matcher(word).matches()) return true;
        // Single character (too short to be PII)
        if (word.length() == 1) return true;
        // Dict or label word match (strip trailing punctuation before comparing)
        String lower = stripTrailingPunct(word).toLowerCase();
        return !lower.isEmpty() && (DICT.contains(lower) || labelWords.contains(lower));
    }

    // ── Format-hint builders ──────────────────────────────────────────────────

    private String buildHint(String type, String original) {
        return switch (type) {
            case "DATE"   -> buildDateHint(original);
            case "AMOUNT" -> buildAmountHint(original);
            case "NUM"    -> buildNumHint(original);
            default       -> null;
        };
    }

    private static String buildDateHint(String s) {
        if (DUTCH_MONTH_PAT.matcher(s).find())  return "d MMMM yyyy|nl";
        if (FRENCH_MONTH_PAT.matcher(s).find()) return "d MMMM yyyy|fr";
        if (s.matches("\\d{1,2}/\\d{1,2}/\\d{4}"))   return "dd/MM/yyyy";
        if (s.matches("\\d{4}-\\d{1,2}-\\d{1,2}"))   return "yyyy-MM-dd";
        if (s.matches("\\d{1,2}-\\d{1,2}-\\d{4}"))   return "dd-MM-yyyy";
        if (s.matches("\\d{1,2}\\.\\d{1,2}\\.\\d{4}")) return "dd.MM.yyyy";
        return "date";
    }

    private static String buildAmountHint(String s) {
        String t = s.trim();
        if (t.startsWith("€")) return "€ #.###,##";
        if (t.startsWith("$")) return "$ #,###.##";
        if (t.startsWith("£")) return "£ #,###.##";
        if (t.startsWith("¥")) return "¥ #,###";
        return "#.###,##";
    }

    private static String buildNumHint(String s) {
        long digitCount = s.chars().filter(Character::isDigit).count();
        return digitCount + " digits";
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private static Set<String> extractLabelWords(String text) {
        Set<String> labels = new LinkedHashSet<>();
        Pattern p = Pattern.compile("(?:^|\\s)(\\w{2,})\\s*:", Pattern.MULTILINE);
        Matcher m = p.matcher(text);
        while (m.find()) {
            labels.add(m.group(1).toLowerCase());
        }
        return labels;
    }

    private static boolean isLongNumeric(String word) {
        String digits = word.replaceAll("[.,\\s]", "");
        return digits.length() > 3 && digits.matches("\\d+");
    }

    private static String stripTrailingPunct(String s) {
        return s.replaceAll("[^\\p{L}\\p{N}]+$", "");
    }

    private String getOrCreate(String type, String original) {
        String existing = originalToToken.get(original);
        if (existing != null) return existing;

        // Normalized deduplication for DATE and AMOUNT: "19 april 2014" and "2014-04-19"
        // should share the same DATE_n token; "593,36" and "593.36" share the same AMOUNT_n.
        if ("DATE".equals(type)) {
            String normNew = ValueParser.normalizeDate(original);
            if (normNew != null) {
                for (Map.Entry<String, String> e : tokenToOriginal.entrySet()) {
                    if (e.getKey().startsWith("DATE_")) {
                        String normExisting = ValueParser.normalizeDate(e.getValue());
                        if (normNew.equals(normExisting)) {
                            originalToToken.put(original, e.getKey());
                            return e.getKey();
                        }
                    }
                }
            }
        } else if ("AMOUNT".equals(type)) {
            BigDecimal normNew = ValueParser.parseNumber(original);
            if (normNew != null) {
                for (Map.Entry<String, String> e : tokenToOriginal.entrySet()) {
                    if (e.getKey().startsWith("AMOUNT_")) {
                        BigDecimal normExisting = ValueParser.parseNumber(e.getValue());
                        if (normExisting != null && normNew.compareTo(normExisting) == 0) {
                            originalToToken.put(original, e.getKey());
                            return e.getKey();
                        }
                    }
                }
            }
        }

        int n = typeCounters.merge(type, 1, Integer::sum);
        String hint = buildHint(type, original);
        String token = hint != null ? type + "_" + n + "{" + hint + "}" : type + "_" + n;
        tokenToOriginal.put(token, original);
        originalToToken.put(original, token);
        return token;
    }
}
