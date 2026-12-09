package io.docflow.core.gen.reader;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts field values from an XLSX document using a CustomerConfig.
 */
public final class XlsxExtractor {

    private static final Pattern CELL_REF = Pattern.compile("([A-Z]+)(\\d+)", Pattern.CASE_INSENSITIVE);

    private XlsxExtractor() {}

    public static ReadResult extract(byte[] xlsxBytes, CustomerConfig config) throws Exception {
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Map<String, Object> scalars = new LinkedHashMap<>();

            for (ReaderDef def : config.getReaders()) {
                if (def.getXlsxCell() != null) {
                    Object val = readCell(sheet, def.getXlsxCell());
                    if (val != null) scalars.put(def.getField(), val);
                } else if (def.getXlsxNamedRange() != null) {
                    Name namedRange = wb.getName(def.getXlsxNamedRange());
                    if (namedRange != null) {
                        String ref = namedRange.getRefersToFormula();
                        if (ref.contains("!")) ref = ref.substring(ref.indexOf('!') + 1).replace("$", "");
                        Object val = readCell(sheet, ref);
                        if (val != null) scalars.put(def.getField(), val);
                    }
                }
            }
            return new ReadResult(scalars, Map.of());
        }
    }

    private static Object readCell(Sheet sheet, String cellRef) {
        Matcher m = CELL_REF.matcher(cellRef.toUpperCase());
        if (!m.matches()) return null;
        int col = columnIndex(m.group(1));
        int row = Integer.parseInt(m.group(2)) - 1; // 0-based
        Row r = sheet.getRow(row);
        if (r == null) return null;
        Cell cell = r.getCell(col);
        if (cell == null) return null;
        return switch (cell.getCellType()) {
            case NUMERIC -> BigDecimal.valueOf(cell.getNumericCellValue());
            case STRING -> cell.getStringCellValue();
            case BOOLEAN -> cell.getBooleanCellValue();
            case FORMULA -> {
                try {
                    FormulaEvaluator eval = cell.getSheet().getWorkbook().getCreationHelper()
                        .createFormulaEvaluator();
                    CellValue cv = eval.evaluate(cell);
                    yield switch (cv.getCellType()) {
                        case NUMERIC -> BigDecimal.valueOf(cv.getNumberValue());
                        case STRING -> cv.getStringValue();
                        default -> null;
                    };
                } catch (Exception e) { yield null; }
            }
            default -> null;
        };
    }

    private static int columnIndex(String col) {
        int result = 0;
        for (char c : col.toCharArray()) result = result * 26 + (c - 'A' + 1);
        return result - 1;
    }
}
