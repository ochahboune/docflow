package io.docflow.core.gen.render;

import org.apache.poi.xwpf.usermodel.*;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRow;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.*;

/**
 * Renders a DOCX template by replacing {{field}} placeholders with values
 * and expanding collection trigger rows into data rows.
 *
 * <p>Scalar replacement uses string substitution on run text.
 * Collection replacement finds the trigger row (cell 0 = {{collectionName}}),
 * removes it and inserts one row per data item in its place.</p>
 */
public final class GenDocxRenderer {

    private GenDocxRenderer() {}

    /**
     * Render a DOCX template.
     *
     * @param templateBytes     the .docx template bytes
     * @param scalarValues      field name to value (BigDecimal, String, etc.)
     * @param collections       collection name to list of rows
     * @param collectionConfigs defines column order for each collection
     * @return rendered DOCX bytes
     */
    public static byte[] render(
        byte[] templateBytes,
        Map<String, Object> scalarValues,
        Map<String, List<Map<String, Object>>> collections,
        List<CollectionRenderConfig> collectionConfigs
    ) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(templateBytes))) {

            // 1. Expand collections first (before scalar replacement, to avoid touching trigger row text)
            for (CollectionRenderConfig crc : collectionConfigs) {
                List<Map<String, Object>> rows = collections.getOrDefault(crc.collectionName(), List.of());
                expandCollection(doc, crc, rows);
            }

            // 2. Replace scalar {{field}} placeholders in all paragraphs and table cells
            for (Map.Entry<String, Object> entry : scalarValues.entrySet()) {
                String placeholder = "{{" + entry.getKey() + "}}";
                String value = entry.getValue() != null ? entry.getValue().toString() : "";
                replacePlaceholder(doc, placeholder, value);
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    // ---- collection expansion --------------------------------------------------

    /**
     * Finds the trigger row (a row whose first cell contains {{collectionName}}),
     * removes it, and inserts one row per data item using the column field order
     * defined in CollectionRenderConfig.
     */
    private static void expandCollection(
        XWPFDocument doc,
        CollectionRenderConfig crc,
        List<Map<String, Object>> dataRows
    ) {
        String trigger = "{{" + crc.collectionName() + "}}";
        List<XWPFTable> tables = doc.getTables();
        for (XWPFTable table : tables) {
            int triggerRowIndex = -1;
            List<XWPFTableRow> rows = table.getRows();
            for (int r = 0; r < rows.size(); r++) {
                XWPFTableRow row = rows.get(r);
                if (!row.getTableCells().isEmpty()) {
                    String cellText = row.getTableCells().get(0).getText();
                    if (cellText != null && cellText.contains(trigger)) {
                        triggerRowIndex = r;
                        break;
                    }
                }
            }
            if (triggerRowIndex < 0) continue;

            // Insert data rows at triggerRowIndex (before the trigger row)
            int insertAt = triggerRowIndex;
            for (Map<String, Object> dataRow : dataRows) {
                XWPFTableRow newRow = table.insertNewTableRow(insertAt);
                List<String> fieldNames = crc.fieldNames();
                for (int col = 0; col < fieldNames.size(); col++) {
                    XWPFTableCell cell = newRow.addNewTableCell();
                    Object val = dataRow.get(fieldNames.get(col));
                    cell.setText(val != null ? val.toString() : "");
                }
                insertAt++;
            }

            // Remove the trigger row (now shifted down by dataRows.size())
            int triggerRowNewIndex = triggerRowIndex + dataRows.size();
            table.removeRow(triggerRowNewIndex);
            break; // each collection appears in one table
        }
    }

    // ---- scalar replacement ---------------------------------------------------

    private static void replacePlaceholder(XWPFDocument doc, String placeholder, String value) {
        // Replace in top-level paragraphs
        for (XWPFParagraph p : doc.getParagraphs()) {
            replaceInParagraph(p, placeholder, value);
        }
        // Replace in table cells
        for (XWPFTable table : doc.getTables()) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    for (XWPFParagraph p : cell.getParagraphs()) {
                        replaceInParagraph(p, placeholder, value);
                    }
                }
            }
        }
    }

    /**
     * Replace placeholder in a paragraph. Handles the case where the placeholder
     * is split across multiple runs by concatenating run texts, checking for the
     * placeholder, then setting the first run with the replaced value and clearing
     * the rest.
     */
    private static void replaceInParagraph(XWPFParagraph paragraph, String placeholder, String value) {
        List<XWPFRun> runs = paragraph.getRuns();
        if (runs == null || runs.isEmpty()) return;

        // Build full text across all runs
        StringBuilder sb = new StringBuilder();
        for (XWPFRun run : runs) {
            String t = run.getText(0);
            sb.append(t != null ? t : "");
        }
        String fullText = sb.toString();

        if (!fullText.contains(placeholder)) return;

        // Replace in full text
        String replaced = fullText.replace(placeholder, value);

        // Set first run to replaced text, clear the others
        runs.get(0).setText(replaced, 0);
        for (int i = 1; i < runs.size(); i++) {
            runs.get(i).setText("", 0);
        }
    }
}
