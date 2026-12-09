package io.docflow.core.gen.reader;

import io.docflow.core.gen.model.FieldSource;
import io.docflow.core.gen.model.FieldType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class XlsxExtractorTest {

    @Test
    void extractCellByReference() throws Exception {
        byte[] xlsxBytes = buildXlsx(wb -> {
            var sheet = wb.createSheet("Sheet1");
            sheet.createRow(0).createCell(0).setCellValue("FAC-2026-001");  // A1
            sheet.getRow(0).createCell(1).setCellValue(19.0);               // B1
        });
        ReaderDef def1 = xlsxCellReader("numero", "A1", FieldType.ID);
        ReaderDef def2 = xlsxCellReader("jours",  "B1", FieldType.NUMBER);
        CustomerConfig config = new CustomerConfig();
        config.setReaders(List.of(def1, def2));
        ReadResult result = XlsxExtractor.extract(xlsxBytes, config);
        assertThat(result.scalars().get("numero")).isEqualTo("FAC-2026-001");
        assertThat(result.scalars().get("jours")).isInstanceOf(Number.class);
    }

    private byte[] buildXlsx(XlsxBuilder builder) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            builder.build(wb);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }
    interface XlsxBuilder { void build(XSSFWorkbook wb) throws Exception; }

    private ReaderDef xlsxCellReader(String field, String cell, FieldType type) {
        ReaderDef d = new ReaderDef(); d.setField(field); d.setXlsxCell(cell);
        d.setType(type); d.setSource(FieldSource.FROM_A);
        return d;
    }
}
