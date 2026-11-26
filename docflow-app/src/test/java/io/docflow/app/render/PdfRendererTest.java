package io.docflow.app.render;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PdfRendererTest {

    private final PdfRenderer renderer = new PdfRenderer();

    @Test
    void pdf_renders_records_as_valid_pdf() throws Exception {
        List<Map<String, Object>> records = List.of(
            Map.of("vendor", "ACME Corp", "total", new BigDecimal("1200.00")),
            Map.of("vendor", "Beta SA",   "total", new BigDecimal("500.00"))
        );

        byte[] bytes = renderer.render(records);

        assertThat(bytes).isNotEmpty();
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            assertThat(doc.getNumberOfPages()).isEqualTo(2);
        }
    }

    @Test
    void pdf_renders_empty_records_as_single_page() throws Exception {
        byte[] bytes = renderer.render(List.of());

        assertThat(bytes).isNotEmpty();
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            assertThat(doc.getNumberOfPages()).isEqualTo(1);
        }
    }

    @Test
    void pdf_format_and_content_type() {
        assertThat(renderer.format()).isEqualTo("pdf");
        assertThat(renderer.contentType()).isEqualTo("application/pdf");
        assertThat(renderer.fileExtension()).isEqualTo("pdf");
    }

    @Test
    void pdf_starts_with_pdf_magic_bytes() throws Exception {
        byte[] bytes = renderer.render(List.of(Map.of("key", "value")));
        // PDF files start with %PDF
        assertThat(new String(bytes, 0, 4)).isEqualTo("%PDF");
    }
}
