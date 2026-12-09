package io.docflow.core.gen.reader;

import io.docflow.core.gen.model.FieldSource;
import io.docflow.core.gen.model.FieldType;
import org.apache.poi.xwpf.usermodel.*;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class DocxExtractorTest {

    @Test
    void extractSameLine_fromParagraph() throws Exception {
        byte[] docxBytes = buildDocx(doc -> {
            XWPFParagraph p = doc.createParagraph();
            p.createRun().setText("Nombre de jours : 19");
        });
        ReaderDef def = sameLineReader("jours", "Nombre de jours", FieldType.NUMBER);
        CustomerConfig config = configWith(List.of(def), List.of());
        ReadResult result = DocxExtractor.extract(docxBytes, config);
        assertThat(result.scalars().get("jours")).isEqualTo(new BigDecimal("19"));
    }

    @Test
    void extractCollection_fromTable() throws Exception {
        byte[] docxBytes = buildDocx(doc -> {
            XWPFTable table = doc.createTable(4, 3); // header + 3 rows
            // Header
            table.getRow(0).getCell(0).setText("Description");
            table.getRow(0).getCell(1).setText("Quantité");
            table.getRow(0).getCell(2).setText("Prix");
            // Data rows
            setRow(table, 1, "Dev", "10", "500,00");
            setRow(table, 2, "Tests", "5", "400,00");
            setRow(table, 3, "Docs", "3", "300,00");
        });
        CollectionReaderDef crd = new CollectionReaderDef();
        crd.setCollection("lignes");
        crd.setTableIndex(0);
        crd.setSkipHeader(true);
        crd.setColumns(List.of(
            colDef("description", 0, FieldType.TEXT),
            colDef("quantite", 1, FieldType.NUMBER),
            colDef("prix_unitaire", 2, FieldType.AMOUNT)
        ));
        CustomerConfig config = configWith(List.of(), List.of(crd));
        ReadResult result = DocxExtractor.extract(docxBytes, config);
        List<Map<String, Object>> rows = result.collections().get("lignes");
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).get("description")).isEqualTo("Dev");
        assertThat(rows.get(0).get("quantite")).isEqualTo(new BigDecimal("10"));
        assertThat(rows.get(2).get("prix_unitaire")).isEqualTo(new BigDecimal("300.00"));
    }

    // helpers
    private byte[] buildDocx(DocxBuilder builder) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            builder.build(doc);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
    interface DocxBuilder { void build(XWPFDocument doc) throws Exception; }

    private void setRow(XWPFTable table, int row, String... vals) {
        for (int i = 0; i < vals.length; i++) table.getRow(row).getCell(i).setText(vals[i]);
    }

    private ReaderDef sameLineReader(String field, String label, FieldType type) {
        ReaderDef d = new ReaderDef(); d.setField(field); d.setLabel(label);
        d.setWhere(ReaderWhere.SAME_LINE); d.setType(type); d.setSource(FieldSource.FROM_A);
        return d;
    }
    private ColumnDef colDef(String name, int index, FieldType type) {
        ColumnDef c = new ColumnDef(); c.setName(name); c.setIndex(index); c.setType(type);
        return c;
    }
    private CustomerConfig configWith(List<ReaderDef> readers, List<CollectionReaderDef> crds) {
        CustomerConfig c = new CustomerConfig(); c.setReaders(readers); c.setCollectionReaders(crds);
        return c;
    }
}
