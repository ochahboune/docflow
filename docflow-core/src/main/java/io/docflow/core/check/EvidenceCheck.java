package io.docflow.core.check;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;
import io.docflow.core.values.ValueParser;

import java.math.BigDecimal;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Verifies every cited scalar value appears on the cited line in the document.
 *
 * Safety rules (CLAUDE.md Rule 2 & 3):
 *   - lineNo == 0  → value cannot be verified → FAIL
 *   - lineNo > 0  → value must appear as a whole token on that exact line → FAIL if absent
 *
 * Text matching: Unicode-aware word boundaries; no substring fallback.
 * Amount matching: whole numeric tokens only; a digit string adjacent to '/', '-', or
 *   a letter or further digits (e.g. 500/2024, INV-500, F500) is NOT an amount.
 */
public class EvidenceCheck implements Check {

    private static final BigDecimal AMOUNT_TOL = ValueParser.NUM_TOL;

    // Whole-number-token pattern:
    //   lookbehind: not preceded by alnum, '/' or '-'
    //   the number: optional leading minus, digit(s) with optional space/comma/dot separators
    //   optional currency suffix
    //   lookahead:  not followed by alnum, '/', '-', or another digit
    private static final Pattern AMOUNT_TOKEN = Pattern.compile(
        "(?<![\\p{L}\\p{N}/\\-])" +
        "-?\\d[\\d ]*(?:[.,]\\d+(?:[.,]\\d+)*)?" +
        "(?:\\s*(?:DH|MAD|EUR|USD))?" +
        "(?![\\p{L}\\p{N}/\\-])",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS
    );

    @Override
    public String id() { return "evidence"; }

    @Override
    public CheckResult evaluate(ExtractionResult extraction, DocumentText document) {
        for (FieldValue fv : extraction.fields().values()) {
            Object value = fv.value();

            int lineNo = fv.lineNo();

            // AR7: lineNo > 0 but null value → extractor cited a line yet returned no value
            // → cannot verify → FAIL (Rule 2: cannot evaluate = fails)
            if (value == null) {
                if (lineNo > 0) {
                    return CheckResult.fail(id(),
                        String.format("champ '%s' cite la ligne %d mais la valeur extraite est nulle — preuve non vérifiable",
                            fv.name(), lineNo));
                }
                continue;
            }

            // B1: lineNo=0 means no citation — cannot verify → FAIL (Rule 2)
            if (lineNo == 0) {
                return CheckResult.fail(id(),
                    String.format("champ '%s' a une valeur mais aucune citation de ligne — preuve non vérifiable",
                        fv.name()));
            }

            if (!document.lineExists(lineNo)) {
                return CheckResult.fail(id(),
                    String.format("champ '%s' cite la ligne %d mais le document n'a que %d lignes",
                        fv.name(), lineNo, document.lineCount()));
            }

            String line = document.line(lineNo);

            if (value instanceof BigDecimal bd) {
                if (!lineContainsAmount(line, bd)) {
                    return CheckResult.fail(id(),
                        String.format("champ '%s' : valeur %s absente de la ligne %d : %s",
                            fv.name(), bd.toPlainString(), lineNo, line));
                }
            } else if (value instanceof String str && !str.isBlank()) {
                if (!lineContainsText(line, str)) {
                    return CheckResult.fail(id(),
                        String.format("champ '%s' : valeur '%s' absente de la ligne %d : %s",
                            fv.name(), str, lineNo, line));
                }
            } else if (value instanceof List<?> items) {
                // AR6: recurse into every sub-FieldValue in the list
                for (Object item : items) {
                    if (item instanceof FieldValue subFv) {
                        CheckResult sub = evaluateOne(subFv, document);
                        if (!sub.passed()) return sub;
                    }
                }
            }
        }
        return CheckResult.pass(id());
    }

    /** Verifies a single FieldValue against the document (shared by scalar and list-item paths). */
    private CheckResult evaluateOne(FieldValue fv, DocumentText document) {
        Object value = fv.value();
        int lineNo = fv.lineNo();
        if (value == null) {
            if (lineNo > 0) {
                return CheckResult.fail(id(),
                    String.format("champ '%s' cite la ligne %d mais la valeur extraite est nulle — preuve non vérifiable",
                        fv.name(), lineNo));
            }
            return CheckResult.pass(id());
        }
        if (lineNo == 0) {
            return CheckResult.fail(id(),
                String.format("champ '%s' a une valeur mais aucune citation de ligne — preuve non vérifiable",
                    fv.name()));
        }
        if (!document.lineExists(lineNo)) {
            return CheckResult.fail(id(),
                String.format("champ '%s' cite la ligne %d mais le document n'a que %d lignes",
                    fv.name(), lineNo, document.lineCount()));
        }
        String line = document.line(lineNo);
        if (value instanceof BigDecimal bd) {
            if (!lineContainsAmount(line, bd)) {
                return CheckResult.fail(id(),
                    String.format("champ '%s' : valeur %s absente de la ligne %d : %s",
                        fv.name(), bd.toPlainString(), lineNo, line));
            }
        } else if (value instanceof String str && !str.isBlank()) {
            if (!lineContainsText(line, str)) {
                return CheckResult.fail(id(),
                    String.format("champ '%s' : valeur '%s' absente de la ligne %d : %s",
                        fv.name(), str, lineNo, line));
            }
        } else if (value instanceof List<?> subItems) {
            for (Object subItem : subItems) {
                if (subItem instanceof FieldValue subFv) {
                    CheckResult sub = evaluateOne(subFv, document);
                    if (!sub.passed()) return sub;
                }
            }
        }
        return CheckResult.pass(id());
    }

    /**
     * Checks whether {@code amount} appears as a standalone numeric token on {@code line}.
     * Adjacent-to-slash, adjacent-to-hyphen, or adjacent-to-letter tokens are excluded.
     * No raw-string fallback — only parsed numeric tokens.
     */
    private boolean lineContainsAmount(String line, BigDecimal amount) {
        var matcher = AMOUNT_TOKEN.matcher(line);
        while (matcher.find()) {
            BigDecimal found = ValueParser.parseNumber(matcher.group());
            if (found != null && ValueParser.approxEqual(found, amount)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether {@code value} appears as a whole word/phrase on {@code line}.
     * Uses Unicode-aware word boundaries (handles accented and Arabic characters).
     * No substring fallback — partial matches do NOT count.
     */
    private boolean lineContainsText(String line, String value) {
        String normLine  = normalizeWs(line);
        String normValue = normalizeWs(value);
        if (normValue.isEmpty()) return true;

        // Unicode-aware boundary: not preceded / followed by Unicode letter, digit, or '_'
        String escaped = Pattern.quote(normValue);
        Pattern p = Pattern.compile(
            "(?<![\\p{L}\\p{N}_])" + escaped + "(?![\\p{L}\\p{N}_])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS
        );
        return p.matcher(normLine).find();
    }

    private String normalizeWs(String s) {
        return s == null ? "" : s.replaceAll("\\s+", " ").trim();
    }
}
