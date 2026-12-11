package io.docflow.codegen;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Walks {@code template.docx} and {@code B_exemple.docx} in the same traversal
 * order, so each {@code {{tag}}} in the template can be aligned to its
 * corresponding sample value in B and the label that sits in front of it.
 */
public final class PlaceholderScan {

    private PlaceholderScan() {}

    public record Scanned(String tag, String label, String sampleValue, String location) {}

    private static final Pattern TAG = Pattern.compile("\\{\\{([a-zA-Z_][a-zA-Z_0-9]*)\\}\\}");

    public static List<Scanned> scan(Path templatePath, Path examplePath) throws Exception {
        byte[] tpl = Files.readAllBytes(templatePath);
        byte[] b   = Files.readAllBytes(examplePath);

        List<Scanned> out = new ArrayList<>();
        try (XWPFDocument tplDoc = new XWPFDocument(new ByteArrayInputStream(tpl));
             XWPFDocument bDoc   = new XWPFDocument(new ByteArrayInputStream(b))) {

            // Walk paragraphs (one list per doc), aligned by index.
            List<XWPFParagraph> tplParas = tplDoc.getParagraphs();
            List<XWPFParagraph> bParas   = bDoc.getParagraphs();
            int bi = 0;
            for (int ti = 0; ti < tplParas.size(); ti++) {
                String tplText = tplParas.get(ti).getText();
                String bText   = (bi < bParas.size()) ? bParas.get(bi).getText() : "";
                for (Scanned s : scanLine(tplText, bText, "paragraph[" + ti + "]")) out.add(s);
                bi++;
            }

            // Walk tables, cell by cell.
            List<XWPFTable> tplTables = tplDoc.getTables();
            List<XWPFTable> bTables   = bDoc.getTables();
            for (int ti = 0; ti < tplTables.size() && ti < bTables.size(); ti++) {
                XWPFTable tt = tplTables.get(ti), bt = bTables.get(ti);
                // Header row (for labels on table cells).
                List<String> headers = new ArrayList<>();
                if (!tt.getRows().isEmpty()) {
                    for (XWPFTableCell c : tt.getRows().get(0).getTableCells())
                        headers.add(c.getText().trim());
                }
                for (int ri = 1; ri < tt.getRows().size() && ri < bt.getRows().size(); ri++) {
                    XWPFTableRow tRow = tt.getRows().get(ri);
                    XWPFTableRow bRow = bt.getRows().get(ri);
                    for (int ci = 0; ci < tRow.getTableCells().size()
                                 && ci < bRow.getTableCells().size(); ci++) {
                        String tText = tRow.getTableCells().get(ci).getText();
                        String bTxt  = bRow.getTableCells().get(ci).getText();
                        Matcher m = TAG.matcher(tText);
                        while (m.find()) {
                            String tag = m.group(1);
                            String header = (ci < headers.size()) ? headers.get(ci) : "";
                            String label  = header.isBlank() ? humanize(tag) : header;
                            out.add(new Scanned(tag, label, bTxt.trim(),
                                "table[" + ti + "].row[" + ri + "].cell[" + ci + "]"));
                        }
                    }
                }
            }
        }
        // De-dup: if the same tag appears twice (e.g. {{montant_ht}} in the totals
        // paragraph AND in the table cell), keep the first occurrence. Both must
        // resolve to the same value anyway.
        Map<String, Scanned> dedup = new LinkedHashMap<>();
        for (Scanned s : out) dedup.putIfAbsent(s.tag(), s);
        return new ArrayList<>(dedup.values());
    }

    /** Extract every {@code {{tag}}} in {@code tplLine}; for each, derive the label
     *  (text immediately before the tag) and the matching sampleValue in {@code bLine}
     *  (text at the same character position + surrounding format). */
    private static List<Scanned> scanLine(String tplLine, String bLine, String loc) {
        List<Scanned> out = new ArrayList<>();
        Matcher m = TAG.matcher(tplLine);
        int tplCursor = 0;
        int bCursor = 0;
        while (m.find()) {
            String tag = m.group(1);
            String prefix = tplLine.substring(tplCursor, m.start());  // text before the tag
            String label  = labelFromPrefix(prefix);
            if (label.isEmpty()) label = humanize(tag);
            // Advance the B cursor past the same prefix.
            int bPrefixEnd = advancePrefix(bLine, bCursor, prefix);
            // The value in B starts right after bPrefixEnd. Look for the delimiter that
            // follows the tag in the template (text immediately after `}}`).
            String suffix = tplLine.substring(m.end(), findNextTagStart(tplLine, m.end()));
            int bValueEnd;
            if (suffix.isBlank()) {
                bValueEnd = bLine.length();
            } else {
                int found = bLine.indexOf(suffix.trim(), bPrefixEnd);
                bValueEnd = (found >= 0) ? found : bLine.length();
            }
            String sampleValue = bLine.substring(Math.min(bPrefixEnd, bLine.length()),
                                                 Math.min(bValueEnd, bLine.length())).trim();
            out.add(new Scanned(tag, label, sampleValue, loc));
            tplCursor = m.end();
            bCursor = bValueEnd;
        }
        return out;
    }

    private static int advancePrefix(String bLine, int from, String prefix) {
        if (prefix.isEmpty()) return from;
        // Match the prefix tolerantly: look for the last non-blank word in the prefix,
        // then land immediately after it.
        String[] words = prefix.trim().split("\\s+");
        if (words.length == 0 || words[words.length - 1].isEmpty()) return from;
        String lastWord = words[words.length - 1];
        int idx = bLine.indexOf(lastWord, from);
        if (idx < 0) return from;
        return idx + lastWord.length();
    }

    private static int findNextTagStart(String tplLine, int fromCursor) {
        Matcher n = TAG.matcher(tplLine);
        if (n.find(fromCursor)) return n.start();
        return tplLine.length();
    }

    /** From "Facture n° : " → "Facture n°". Returns empty when the extracted text
     *  is noise (lone paren / only special chars) so the caller falls back to a
     *  humanised tag name. */
    private static String labelFromPrefix(String prefix) {
        String s = prefix.strip();
        // strip trailing + leading punctuation
        while (!s.isEmpty() && "·:-—–()[]{}.,;%".indexOf(s.charAt(s.length() - 1)) >= 0) {
            s = s.substring(0, s.length() - 1).strip();
        }
        while (!s.isEmpty() && "·:-—–()[]{}.,;%".indexOf(s.charAt(0)) >= 0) {
            s = s.substring(1).strip();
        }
        // Require at least two letters of actual content, else treat as noise.
        int letters = 0;
        for (char c : s.toCharArray()) if (Character.isLetter(c)) letters++;
        return letters >= 2 ? s : "";
    }

    private static String humanize(String tag) {
        StringBuilder sb = new StringBuilder();
        boolean upper = true;
        for (char c : tag.toCharArray()) {
            if (c == '_') { sb.append(' '); upper = true; }
            else { sb.append(upper ? Character.toUpperCase(c) : c); upper = false; }
        }
        return sb.toString();
    }
}
