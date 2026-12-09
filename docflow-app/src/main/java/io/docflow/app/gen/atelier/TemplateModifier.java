package io.docflow.app.gen.atelier;

import org.apache.poi.xwpf.usermodel.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * Inserts {{fieldName}} placeholders in a DOCX template by finding and replacing the exact text.
 */
public final class TemplateModifier {

    private TemplateModifier() {}

    /**
     * Finds 'originalText' in the DOCX and replaces it with {{fieldName}}.
     * Handles text split across runs by consolidating them.
     * Returns the modified DOCX bytes, or the original if text not found.
     */
    public static byte[] insertPlaceholder(byte[] docxBytes, String originalText, String fieldName)
            throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docxBytes))) {
            String placeholder = "{{" + fieldName + "}}";
            boolean replaced = false;

            for (XWPFParagraph para : doc.getParagraphs()) {
                if (replaceInParagraph(para, originalText, placeholder)) replaced = true;
            }
            for (XWPFTable table : doc.getTables()) {
                for (XWPFTableRow row : table.getRows()) {
                    for (XWPFTableCell cell : row.getTableCells()) {
                        for (XWPFParagraph para : cell.getParagraphs()) {
                            if (replaceInParagraph(para, originalText, placeholder)) replaced = true;
                        }
                    }
                }
            }

            if (!replaced) return docxBytes; // text not found, return original

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    /**
     * Consolidates all runs of a paragraph into one, does the replacement,
     * then re-assigns the text to the first run. Preserves the first run's formatting.
     */
    private static boolean replaceInParagraph(XWPFParagraph para, String original, String replacement) {
        List<XWPFRun> runs = para.getRuns();
        if (runs.isEmpty()) return false;

        // Build concatenated text
        StringBuilder sb = new StringBuilder();
        for (XWPFRun r : runs) {
            String t = r.getText(0);
            if (t != null) sb.append(t);
        }
        String full = sb.toString();
        if (!full.contains(original)) return false;

        String replaced = full.replace(original, replacement);

        // Clear all runs and set first run to replaced text
        for (int i = runs.size() - 1; i > 0; i--) para.removeRun(i);
        runs.get(0).setText(replaced, 0);
        return true;
    }
}
