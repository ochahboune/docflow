package io.docflow.core.document;

import java.util.List;

/**
 * Text content of a document, with per-line access and metadata.
 * Lines are 1-based (line 1 = index 0).
 */
public record DocumentText(
        List<String> lines,   // all lines, in order
        TextSource source,
        int pageCount
) {
    public enum TextSource { TEXT_LAYER, OCR }

    public String fullText() {
        return String.join("\n", lines);
    }

    /** 1-based line access. Returns empty string for out-of-range. */
    public String line(int lineNo) {
        if (lineNo < 1 || lineNo > lines.size()) return "";
        return lines.get(lineNo - 1);
    }

    public int lineCount() { return lines.size(); }

    public boolean lineExists(int lineNo) {
        return lineNo >= 1 && lineNo <= lines.size();
    }

    /**
     * Text sanity check: at least MIN_CHARS characters AND
     * contains at least one financial marker (amount near total keyword OR 15-digit ID).
     */
    public boolean isSane(int minChars) {
        String text = fullText();
        if (text.length() < minChars) return false;
        // 15-digit ID pattern (Moroccan ICE, etc.)
        if (text.matches("(?s).*\\b\\d{15}\\b.*")) return true;
        // Amount near financial keyword (EN/FR/NL/AR)
        return text.matches(
            "(?si).*(total|subtotal|montant|amount|invoice|facture|factuur|" +
            "tax|tva|btw|ttc|ht|net|balance|due|solde|totaal|bedrag|subtotaal).*\\d[\\d.,\\s]+.*");
    }

    public static DocumentText of(String text, TextSource source, int pageCount) {
        List<String> lines = List.of(text.split("\n", -1));
        return new DocumentText(lines, source, pageCount);
    }
}
