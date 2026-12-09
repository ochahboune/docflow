package io.docflow.app.render;

import io.docflow.core.render.RecordRenderer;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Renders records to .xlsx format.
 *
 * <p>Amount precision rule (CLAUDE.md Rule 5 — BigDecimal everywhere, never double/float):
 * <ul>
 *   <li>BigDecimal with ≤ 15 significant digits: written as a numeric cell with format
 *       {@code #,##0.00}; readers reconstruct via
 *       {@code BigDecimal.valueOf(d).setScale(scale, HALF_UP)}.</li>
 *   <li>BigDecimal with &gt; 15 significant digits: written as a string cell to preserve
 *       all digits exactly; a companion {@code _exact} column (boolean numeric) flags the
 *       column so readers know to parse the cell as text rather than numeric.</li>
 * </ul>
 */
@Component
public class ExcelRenderer implements RecordRenderer {

    private static final int MAX_SAFE_SIG_DIGITS = 15;

    @Override
    public String format() { return "xlsx"; }

    @Override
    public String contentType() {
        return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    }

    @Override
    public String fileExtension() { return "xlsx"; }

    @Override
    public byte[] render(List<Map<String, Object>> records) throws RenderException {
        // Collect all keys (sorted) from union of all records
        TreeSet<String> keySet = new TreeSet<>();
        for (Map<String, Object> record : records) keySet.addAll(record.keySet());

        // Identify high-precision BigDecimal columns that need a companion _exact flag column
        java.util.Set<String> exactCols = new java.util.LinkedHashSet<>();
        for (Map<String, Object> record : records) {
            for (Map.Entry<String, Object> entry : record.entrySet()) {
                if (entry.getValue() instanceof BigDecimal bd && isHighPrecision(bd)) {
                    exactCols.add(entry.getKey());
                }
            }
        }
        // Add companion columns: "fieldName_exact" (a boolean flag: 1 = text, 0 = numeric)
        for (String col : exactCols) keySet.add(col + "_exact");

        List<String> headers = new ArrayList<>(keySet);

        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            XSSFSheet sheet = workbook.createSheet("Records");

            Font boldFont = workbook.createFont();
            boldFont.setBold(true);
            CellStyle headerStyle = workbook.createCellStyle();
            headerStyle.setFont(boldFont);

            DataFormat dataFormat = workbook.createDataFormat();
            CellStyle amountStyle = workbook.createCellStyle();
            amountStyle.setDataFormat(dataFormat.getFormat("#,##0.00"));

            // Header row
            XSSFRow headerRow = sheet.createRow(0);
            for (int i = 0; i < headers.size(); i++) {
                XSSFCell cell = headerRow.createCell(i);
                cell.setCellValue(headers.get(i));
                cell.setCellStyle(headerStyle);
            }

            // Data rows
            int rowIdx = 1;
            for (Map<String, Object> record : records) {
                XSSFRow row = sheet.createRow(rowIdx++);
                for (int i = 0; i < headers.size(); i++) {
                    String col = headers.get(i);
                    XSSFCell cell = row.createCell(i);

                    // Companion exact-flag column
                    if (col.endsWith("_exact")) {
                        String baseCol = col.substring(0, col.length() - 6);
                        boolean isExact = exactCols.contains(baseCol)
                                && record.get(baseCol) instanceof BigDecimal bd
                                && isHighPrecision(bd);
                        cell.setCellValue(isExact ? 1.0 : 0.0);
                        continue;
                    }

                    Object val = record.get(col);
                    if (val instanceof BigDecimal bd) {
                        if (isHighPrecision(bd)) {
                            // Store exact decimal string — precision cannot survive double
                            cell.setCellValue(bd.toPlainString());
                        } else {
                            cell.setCellValue(bd.doubleValue());
                            cell.setCellStyle(amountStyle);
                        }
                    } else if (val instanceof Number n) {
                        cell.setCellValue(n.doubleValue());
                    } else {
                        cell.setCellValue(val == null ? "" : val.toString());
                    }
                }
            }

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            workbook.write(baos);
            return baos.toByteArray();
        } catch (IOException e) {
            throw new RenderException("Failed to render Excel workbook", e);
        }
    }

    /**
     * Returns true when the BigDecimal has more significant digits than a double can represent
     * faithfully (IEEE 754 double carries ~15.9 decimal digits).
     */
    static boolean isHighPrecision(BigDecimal bd) {
        if (bd == null) return false;
        // precision() returns the total count of significant digits
        return bd.round(MathContext.DECIMAL64).precision() > MAX_SAFE_SIG_DIGITS;
    }

    /**
     * Reconstructs a BigDecimal from a numeric cell value, rounding to the given scale.
     * Call this in readers for cells where {@code _exact} flag is 0 (normal numeric cell).
     */
    public static BigDecimal fromNumericCell(double cellValue, int scale) {
        return BigDecimal.valueOf(cellValue).setScale(scale, RoundingMode.HALF_UP);
    }
}
