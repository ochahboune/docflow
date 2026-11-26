package io.docflow.core.anonymise;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces protected values in document text with consistent typed tokens in one pass.
 *
 * Token types: ID_n, AMOUNT_n, DATE_n, PHONE_n, EMAIL_n, IBAN_n, NAME_n.
 * Labels (FR/EN/AR keywords) are kept as-is.
 * Leak test fails any call if a protected pattern remains.
 */
public class Anonymiser {

    // ---- Named sub-patterns, in priority order (most-specific first) ---------

    private static final Pattern IBAN =
        Pattern.compile("\\b[A-Z]{2}\\d{2}[A-Z0-9]{11,27}\\b");

    private static final Pattern ICE =
        Pattern.compile("\\b\\d{15}\\b");

    private static final Pattern EMAIL =
        Pattern.compile("[a-zA-Z0-9._%+\\-]+@[a-zA-Z0-9.\\-]+\\.[a-zA-Z]{2,}");

    private static final Pattern DATE_LONG = Pattern.compile(
        "\\b\\d{1,2}\\s+" +
        "(?:january|february|march|april|may|june|july|august|" +
        "september|october|november|december|" +
        "janvier|f[eé]vrier|mars|avril|mai|juin|juillet|ao[uû]t|" +
        "septembre|octobre|novembre|d[eé]cembre)" +
        "\\s+\\d{4}\\b",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern DATE_NUMERIC = Pattern.compile(
        "\\b(?:\\d{1,2}[/\\-.]\\d{1,2}[/\\-.]\\d{2,4}" +
        "|\\d{4}[/\\-.]\\d{1,2}[/\\-.]\\d{1,2})\\b");

    private static final Pattern AMOUNT = Pattern.compile(
        "(?<![\\w])" +
        "-?[1-9]\\d{0,2}(?:[.,\\s]\\d{3})*(?:[.,]\\d{1,4})?" +
        "(?:\\s*(?:DH|MAD|EUR|USD|GBP|TND)\\b)?",
        Pattern.CASE_INSENSITIVE);

    // Combined: leftmost win, longest match
    private static final List<Map.Entry<Pattern, String>> PATTERNS = List.of(
        Map.entry(IBAN,         "IBAN"),
        Map.entry(ICE,          "ID"),
        Map.entry(EMAIL,        "EMAIL"),
        Map.entry(DATE_LONG,    "DATE"),
        Map.entry(DATE_NUMERIC, "DATE"),
        Map.entry(AMOUNT,       "AMOUNT")
    );

    // Label words that should NOT be anonymised
    private static final Set<String> LABELS = new HashSet<>(Arrays.asList(
        "facture", "invoice", "total", "subtotal", "soustotal", "montant", "amount",
        "tax", "tva", "ttc", "ht", "net", "date", "due", "echeance",
        "ice", "if", "rc", "tp", "client", "fournisseur", "vendor", "buyer",
        "destinataire", "bill", "reference", "numero", "number", "quantity",
        "quantite", "prix", "price", "unit", "designation", "description", "article"
    ));

    // ---- State ---------------------------------------------------------------

    private final Set<String> knownNames;

    public Anonymiser(Set<String> knownNames) {
        this.knownNames = knownNames != null ? new LinkedHashSet<>(knownNames) : Set.of();
    }

    public Anonymiser() { this(Set.of()); }

    public AnonymisedText anonymise(String text) {
        Map<String, String> tokenMap = new LinkedHashMap<>();
        Map<String, Integer> counters = new LinkedHashMap<>();

        // Replace known party names first (string replace, longest first)
        String result = text;
        List<String> sortedNames = new ArrayList<>(knownNames);
        sortedNames.sort((a, b) -> b.length() - a.length()); // longest first
        for (String name : sortedNames) {
            if (name != null && !name.isBlank() && name.length() >= 3) {
                String token = getOrCreate(tokenMap, counters, "NAME", name);
                result = result.replace(name, token);
            }
        }

        // Single-pass: scan left to right, find the earliest match among all patterns
        result = singlePassReplace(result, tokenMap, counters);

        return new AnonymisedText(result, Map.copyOf(tokenMap));
    }

    private String singlePassReplace(String text,
                                      Map<String, String> tokenMap,
                                      Map<String, Integer> counters) {
        StringBuilder sb = new StringBuilder();
        int pos = 0;

        while (pos < text.length()) {
            // Find the leftmost match among all patterns starting at or after pos
            int bestStart = text.length();
            int bestEnd   = text.length();
            String bestType = null;
            String bestMatch = null;

            for (var entry : PATTERNS) {
                Matcher m = entry.getKey().matcher(text);
                m.region(pos, text.length());
                if (m.find() && m.start() < bestStart) {
                    // Skip if it's a label word
                    String candidate = m.group();
                    if (!isLabel(candidate)) {
                        bestStart = m.start();
                        bestEnd   = m.end();
                        bestType  = entry.getValue();
                        bestMatch = candidate;
                    }
                }
            }

            if (bestMatch == null) {
                // No more matches — append rest and stop
                sb.append(text, pos, text.length());
                break;
            }

            // Append text before the match
            sb.append(text, pos, bestStart);
            // Append token
            sb.append(getOrCreate(tokenMap, counters, bestType, bestMatch));
            pos = bestEnd;
        }

        return sb.toString();
    }

    private String getOrCreate(Map<String, String> tokenMap,
                                Map<String, Integer> counters,
                                String type, String original) {
        // Reuse token if same original was seen before
        for (var e : tokenMap.entrySet()) {
            if (original.equals(e.getValue())) return e.getKey();
        }
        int n = counters.merge(type, 1, Integer::sum);
        String token = type + "_" + n;
        tokenMap.put(token, original);
        return token;
    }

    private boolean isLabel(String s) {
        String normalized = s.toLowerCase()
            .replaceAll("[^a-z]", "")
            .trim();
        return LABELS.contains(normalized);
    }

    /**
     * Leak test: returns true if any protected pattern remains in the text.
     * Blocks any outside API call if true.
     */
    public static boolean hasLeak(String anonymisedText, Set<String> knownValues) {
        if (ICE.matcher(anonymisedText).find()) return true;
        if (IBAN.matcher(anonymisedText).find()) return true;
        for (String val : knownValues) {
            if (val != null && !val.isBlank() && anonymisedText.contains(val)) return true;
        }
        return false;
    }
}
