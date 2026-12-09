package io.docflow.core.gen.render;

import org.apache.poi.xwpf.usermodel.*;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class GenDocxRendererTest {

    @Test
    void simpleFields_areReplaced() throws Exception {
        byte[] template = buildTemplate(doc -> {
            doc.createParagraph().createRun().setText("Facture {{numero_facture}}");
            doc.createParagraph().createRun().setText("Montant : {{montant_ttc}}");
            doc.createParagraph().createRun().setText("En lettres : {{montant_en_lettres}}");
        });

        Map<String, Object> values = new LinkedHashMap<>();
        values.put("numero_facture", "FAC-2026-001");
        values.put("montant_ttc", new BigDecimal("68400.00"));
        values.put("montant_en_lettres", "soixante-huit mille quatre cents dirhams");

        byte[] rendered = GenDocxRenderer.render(template, values, Map.of(), List.of());

        String text = extractAllText(rendered);
        assertThat(text).contains("FAC-2026-001");
        assertThat(text).contains("68400.00");
        assertThat(text).contains("soixante-huit mille");
    }

    @Test
    void collection_rendersThreeRows() throws Exception {
        byte[] template = buildTemplate(doc -> {
            // Header row + loop row
            XWPFTable table = doc.createTable(2, 3);
            table.getRow(0).getCell(0).setText("Description");
            table.getRow(0).getCell(1).setText("Qté");
            table.getRow(0).getCell(2).setText("Total");
            // The second row is the loop trigger: {{lignes}} in first cell
            table.getRow(1).getCell(0).setText("{{lignes}}");
            table.getRow(1).getCell(1).setText("");
            table.getRow(1).getCell(2).setText("");
        });

        List<Map<String, Object>> lignes = List.of(
            Map.of("description", "Dev",   "quantite", "10", "total_ligne", "5000.00"),
            Map.of("description", "Tests", "quantite", "5",  "total_ligne", "2000.00"),
            Map.of("description", "Docs",  "quantite", "3",  "total_ligne", "900.00")
        );
        // CollectionRenderConfig maps collection rows to column order
        CollectionRenderConfig crc = new CollectionRenderConfig("lignes",
            List.of("description", "quantite", "total_ligne"));

        byte[] rendered = GenDocxRenderer.render(template, Map.of(), Map.of("lignes", lignes), List.of(crc));

        XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(rendered));
        XWPFTable table = doc.getTables().get(0);
        // header row + 3 data rows = 4 total
        assertThat(table.getRows()).hasSize(4);
        assertThat(table.getRow(1).getCell(0).getText()).isEqualTo("Dev");
        assertThat(table.getRow(3).getCell(0).getText()).isEqualTo("Docs");
    }

    @Test
    void pdfConversion_producesNonEmptyBytesOrSkipsGracefully() throws Exception {
        byte[] template = buildTemplate(doc ->
            doc.createParagraph().createRun().setText("Test {{field}}"));
        byte[] rendered = GenDocxRenderer.render(template,
            Map.of("field", "valeur"), Map.of(), List.of());

        // Try PDF conversion; if LibreOffice absent, GenPdfConverter returns null
        byte[] pdf = GenPdfConverter.convert(rendered);
        // Either null (LibreOffice absent) or a non-empty byte array
        if (pdf != null) {
            assertThat(pdf).isNotEmpty();
            assertThat(pdf).startsWith(new byte[]{'%', 'P', 'D', 'F'});
        }
        // If null, that's acceptable — we just log a message
    }

    // helpers
    private byte[] buildTemplate(DocxBuilder builder) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            builder.build(doc);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
    interface DocxBuilder { void build(XWPFDocument doc) throws Exception; }

    private String extractAllText(byte[] docxBytes) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docxBytes))) {
            StringBuilder sb = new StringBuilder();
            doc.getParagraphs().forEach(p -> sb.append(p.getText()).append("\n"));
            doc.getTables().forEach(t -> t.getRows().forEach(r ->
                r.getTableCells().forEach(c -> sb.append(c.getText()).append(" "))));
            return sb.toString();
        }
    }
}
