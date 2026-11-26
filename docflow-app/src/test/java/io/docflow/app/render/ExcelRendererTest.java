package io.docflow.app.render;

import io.docflow.core.render.RecordRenderer;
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
}
