package io.docflow.app.render;

import io.docflow.core.render.RecordRenderer;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

@Component
public class ExcelRenderer implements RecordRenderer {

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
        for (Map<String, Object> record : records) {
            keySet.addAll(record.keySet());
        }
        List<String> headers = new ArrayList<>(keySet);

        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            XSSFSheet sheet = workbook.createSheet("Records");

            // Bold header style
            Font boldFont = workbook.createFont();
            boldFont.setBold(true);
            CellStyle headerStyle = workbook.createCellStyle();
            headerStyle.setFont(boldFont);

            // Row 0: header
            XSSFRow headerRow = sheet.createRow(0);
            for (int i = 0; i < headers.size(); i++) {
                XSSFCell cell = headerRow.createCell(i);
                cell.setCellValue(headers.get(i));
                cell.setCellStyle(headerStyle);
            }

            // Rows 1+: data
            int rowIdx = 1;
            for (Map<String, Object> record : records) {
                XSSFRow row = sheet.createRow(rowIdx++);
                for (int i = 0; i < headers.size(); i++) {
                    Object val = record.get(headers.get(i));
                    XSSFCell cell = row.createCell(i);
                    if (val instanceof BigDecimal bd) {
                        cell.setCellValue(bd.doubleValue());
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
}
