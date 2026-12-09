package io.docflow.app.render;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ExcelRendererTest {

    @Test
    void excel_renders_records() throws Exception {
        Map<String, Object> r1 = new LinkedHashMap<>();
        r1.put("name", "Alice");
        r1.put("amount", new BigDecimal("100.50"));

        Map<String, Object> r2 = new LinkedHashMap<>();
        r2.put("name", "Bob");
        r2.put("amount", new BigDecimal("200.00"));

        ExcelRenderer renderer = new ExcelRenderer();
        byte[] bytes = renderer.render(List.of(r1, r2));

        assertThat(bytes).isNotEmpty();

        // Parse the workbook back to verify
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            XSSFSheet sheet = wb.getSheet("Records");
            assertThat(sheet).isNotNull();

            // Row 0 = headers, rows 1 and 2 = data
            assertThat(sheet.getLastRowNum()).isEqualTo(2); // 0-indexed, so 3 rows total

            XSSFRow headerRow = sheet.getRow(0);
            assertThat(headerRow.getCell(0).getStringCellValue()).isEqualTo("amount");
            assertThat(headerRow.getCell(1).getStringCellValue()).isEqualTo("name");

            XSSFRow dataRow1 = sheet.getRow(1);
            assertThat(dataRow1.getCell(0).getNumericCellValue()).isEqualTo(100.50);
            assertThat(dataRow1.getCell(1).getStringCellValue()).isEqualTo("Alice");

            XSSFRow dataRow2 = sheet.getRow(2);
            assertThat(dataRow2.getCell(0).getNumericCellValue()).isEqualTo(200.00);
            assertThat(dataRow2.getCell(1).getStringCellValue()).isEqualTo("Bob");
        }
    }

    @Test
    void excel_renders_empty_records() throws Exception {
        ExcelRenderer renderer = new ExcelRenderer();
        byte[] bytes = renderer.render(List.of());

        assertThat(bytes).isNotEmpty();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            XSSFSheet sheet = wb.getSheet("Records");
            assertThat(sheet).isNotNull();
            assertThat(sheet.getLastRowNum()).isEqualTo(0); // only header row (index 0)
        }
    }

    @Test
    void excel_header_row_is_bold() throws Exception {
        Map<String, Object> r1 = new LinkedHashMap<>();
        r1.put("field", "value");

        ExcelRenderer renderer = new ExcelRenderer();
        byte[] bytes = renderer.render(List.of(r1));

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            XSSFSheet sheet = wb.getSheet("Records");
            XSSFRow headerRow = sheet.getRow(0);
            assertThat(headerRow.getCell(0).getCellStyle().getFont().getBold()).isTrue();
        }
    }

    /**
     * AR10 — real requirement: a BigDecimal with ≤ 15 significant digits must be written as
     * a NUMERIC cell so that readers can reconstruct the exact value via
     * {@link ExcelRenderer#fromNumericCell(double, int)} at the field's declared scale.
     */
    @Test
    void low_precision_bigdecimal_written_as_numeric_cell_with_round_trip() throws Exception {
        // 1200.50 has 6 significant digits (well within the ≤15 safe range)
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("amount", new BigDecimal("1200.50"));

        byte[] bytes = new ExcelRenderer().render(List.of(record));

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            XSSFSheet sheet = wb.getSheet("Records");
            XSSFRow dataRow = sheet.getRow(1);
            // "amount" is the only column; headers are at row 0
            XSSFCell cell = dataRow.getCell(0);

            assertThat(cell.getCellType())
                .as("≤15 significant digits must produce a NUMERIC cell")
                .isEqualTo(CellType.NUMERIC);

            // Round-trip via fromNumericCell at scale 2 must reproduce the original value exactly
            BigDecimal roundTripped = ExcelRenderer.fromNumericCell(cell.getNumericCellValue(), 2);
            assertThat(roundTripped)
                .as("fromNumericCell must round-trip 1200.50 exactly at scale 2")
                .isEqualByComparingTo(new BigDecimal("1200.50"));
        }
    }

    /**
     * AR10 — real requirement: a BigDecimal with &gt; 15 significant digits must be written as
     * a STRING cell (preserving all digits) and an accompanying {@code amount_exact} companion
     * column must be set to 1 to signal readers that the cell is text, not numeric.
     *
     * <p>Why the original test postcondition was impossible: the value
     * {@code 1234567890.123456789} has 19 significant digits. IEEE 754 double carries only
     * ~15.9 significant decimal digits, so the double nearest to this value is
     * {@code 1234567890.1234567} (truncated). No NUMERIC cell can round-trip 19 significant
     * digits — {@code BigDecimal.valueOf(cellValue).toPlainString()} will never equal the
     * original string. The correct implementation therefore stores the value as a STRING cell
     * and uses the companion flag column so readers know to parse it as text.
     */
    @Test
    void high_precision_bigdecimal_written_as_string_cell_with_exact_flag() throws Exception {
        // 1234567890.123456789 has 19 significant digits — cannot survive conversion to double
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("amount", new BigDecimal("1234567890.123456789"));

        byte[] bytes = new ExcelRenderer().render(List.of(record));

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            XSSFSheet sheet = wb.getSheet("Records");

            // Locate "amount" and "amount_exact" columns from the header row
            XSSFRow headerRow = sheet.getRow(0);
            int amountCol = -1, exactCol = -1;
            for (int i = 0; i < headerRow.getLastCellNum(); i++) {
                String h = headerRow.getCell(i).getStringCellValue();
                if ("amount".equals(h))       amountCol = i;
                if ("amount_exact".equals(h)) exactCol  = i;
            }
            assertThat(amountCol).as("'amount' column must exist").isNotNegative();
            assertThat(exactCol).as("'amount_exact' companion column must exist").isNotNegative();

            XSSFRow dataRow = sheet.getRow(1);
            XSSFCell amountCell = dataRow.getCell(amountCol);
            XSSFCell exactCell  = dataRow.getCell(exactCol);

            assertThat(amountCell.getCellType())
                .as(">15 significant digits must produce a STRING cell")
                .isEqualTo(CellType.STRING);
            assertThat(amountCell.getStringCellValue())
                .as("STRING cell must preserve all 19 significant digits exactly")
                .isEqualTo("1234567890.123456789");
            assertThat(exactCell.getNumericCellValue())
                .as("companion _exact flag must be 1.0 for a text cell")
                .isEqualTo(1.0);
        }
    }
}
