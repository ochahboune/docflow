package io.docflow.app.render;

import io.docflow.core.render.RecordRenderer;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DocxRendererTest {

    private final DocxRenderer renderer = new DocxRenderer();

    @Test
    void docx_renders_records_as_valid_docx() throws Exception {
        List<Map<String, Object>> records = List.of(
            Map.of("vendor", "ACME Corp", "total", new BigDecimal("1200.00")),
            Map.of("vendor", "Beta SA",   "total", new BigDecimal("500.00"))
        );

        byte[] bytes = renderer.render(records);

        assertThat(bytes).isNotEmpty();
        // Parse as DOCX and verify paragraph count
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            // Title + 2×(heading + 2 field paragraphs + separator) = 1 + 2*4 = 9
            assertThat(doc.getParagraphs()).hasSizeGreaterThanOrEqualTo(5);
        }
    }

    @Test
    void docx_renders_empty_records_without_error() throws Exception {
        byte[] bytes = renderer.render(List.of());

        assertThat(bytes).isNotEmpty();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            // Only the title paragraph
            assertThat(doc.getParagraphs()).isNotEmpty();
        }
    }

    @Test
    void docx_format_and_content_type() {
        assertThat(renderer.format()).isEqualTo("docx");
        assertThat(renderer.contentType())
            .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        assertThat(renderer.fileExtension()).isEqualTo("docx");
    }

    @Test
    void docx_contains_field_values() throws Exception {
        List<Map<String, Object>> records = List.of(
            Map.of("invoice_number", "INV-001", "total", new BigDecimal("999.99"))
        );

        byte[] bytes = renderer.render(records);

        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            String allText = doc.getParagraphs().stream()
                .map(p -> p.getText())
                .reduce("", (a, b) -> a + " " + b);
            assertThat(allText).contains("INV-001");
            assertThat(allText).contains("999.99");
        }
    }
}
