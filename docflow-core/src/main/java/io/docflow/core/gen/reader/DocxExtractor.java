package io.docflow.core.gen.reader;

import io.docflow.core.gen.model.FieldType;
import io.docflow.core.values.ValueParser;
import org.apache.poi.xwpf.usermodel.*;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Extracts field values from a DOCX document using a CustomerConfig.
 */
public final class DocxExtractor {

    private DocxExtractor() {}

    public static ReadResult extract(byte[] docxBytes, CustomerConfig config) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docxBytes))) {
            // Extract paragraph text into lines for label-based extraction
            List<String> lines = new ArrayList<>();
            for (XWPFParagraph p : doc.getParagraphs()) {
                String text = p.getText();
                if (!text.isBlank()) lines.add(text);
            }

            // Label-based readers
            Map<String, Object> scalars = new LinkedHashMap<>(
                LabelExtractor.extract(lines, config.getReaders()));

            // Direct DOCX named field readers (content controls)
            for (ReaderDef def : config.getReaders()) {
                if (def.getDocxField() != null && !scalars.containsKey(def.getField())) {
                    String value = findDocxField(doc, def.getDocxField());
                    if (value != null) scalars.put(def.getField(), coerce(value, def.getType()));
                }
            }

            // Collection readers (table-based)
            Map<String, List<Map<String, Object>>> collections = new LinkedHashMap<>();
            List<XWPFTable> tables = doc.getTables();
            for (CollectionReaderDef crd : config.getCollectionReaders()) {
                int tableIdx = crd.getTableIndex();
                if (tableIdx >= tables.size()) continue;
                XWPFTable table = tables.get(tableIdx);
                List<XWPFTableRow> rows = table.getRows();

                // Determine start row
                int startRow = crd.isSkipHeader() ? 1 : 0;
                if (crd.getStartMarker() != null) {
                    // Find the row AFTER the one containing the marker
                    for (int r = 0; r < rows.size(); r++) {
                        if (rows.get(r).getTableCells().stream()
                                .anyMatch(c -> c.getText().contains(crd.getStartMarker()))) {
                            startRow = r + 1;
                            break;
                        }
                    }
                }

                List<Map<String, Object>> collRows = new ArrayList<>();
                for (int r = startRow; r < rows.size(); r++) {
                    XWPFTableRow row = rows.get(r);
                    Map<String, Object> rowMap = new LinkedHashMap<>();
                    boolean hasData = false;
                    for (ColumnDef col : crd.getColumns()) {
                        int cellIdx = col.getIndex();
                        if (cellIdx < row.getTableCells().size()) {
                            String cellText = row.getTableCells().get(cellIdx).getText().trim();
                            if (!cellText.isBlank()) {
                                rowMap.put(col.getName(), coerce(cellText, col.getType()));
                                hasData = true;
                            }
                        }
                    }
                    if (hasData) collRows.add(rowMap);
                }
                collections.put(crd.getCollection(), collRows);
            }

            return new ReadResult(scalars, collections);
        }
    }

    private static String findDocxField(XWPFDocument doc, String fieldName) {
        for (XWPFParagraph p : doc.getParagraphs()) {
            if (p.getText().contains(fieldName)) return p.getText().trim();
        }
        return null;
    }

    static Object coerce(String text, FieldType type) {
        if (text == null || text.isBlank()) return text;
        return switch (type) {
            case NUMBER -> {
                BigDecimal bd = ValueParser.parseNumber(text);
                yield bd != null ? bd : text;
            }
            case AMOUNT, PERCENT -> {
                BigDecimal bd = ValueParser.parseNumber(text);
                yield bd != null ? bd.setScale(2, RoundingMode.HALF_UP) : text;
            }
            default -> text.trim();
        };
    }
}
