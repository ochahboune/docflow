package io.docflow.core.document;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentTextTest {

    // ---- isSane() boundary tests (WEAK 1.11) ---------------------------------

    @Test
    void isSane_fails_when_text_shorter_than_min_chars() {
        var doc = DocumentText.of("Total: 1200.00", DocumentText.TextSource.TEXT_LAYER, 1);
        // 14 chars < 100 → too short regardless of content
        assertThat(doc.isSane(100)).isFalse();
    }

    @Test
    void isSane_fails_one_char_below_min_chars_threshold() {
        String text = "Total: 1200.00" + " ".repeat(85); // 99 chars, has financial keyword
        var doc = DocumentText.of(text, DocumentText.TextSource.TEXT_LAYER, 1);
        assertThat(doc.isSane(100)).isFalse();
    }

    @Test
    void isSane_passes_at_exactly_min_chars_with_financial_keyword() {
        String base = "Invoice Total: 1200.00";
        String text = base + " ".repeat(100 - base.length()); // exactly 100 chars
        var doc = DocumentText.of(text, DocumentText.TextSource.TEXT_LAYER, 1);
        assertThat(doc.isSane(100)).isTrue();
    }

    @Test
    void isSane_fails_at_min_chars_with_no_markers() {
        String text = "a".repeat(100); // 100 chars but no financial markers
        var doc = DocumentText.of(text, DocumentText.TextSource.TEXT_LAYER, 1);
        assertThat(doc.isSane(100)).isFalse();
    }

    @Test
    void isSane_passes_with_15_digit_id_even_without_keyword() {
        String text = "REF: 123456789000001" + " ".repeat(80); // 100 chars, 15-digit ICE
        var doc = DocumentText.of(text, DocumentText.TextSource.TEXT_LAYER, 1);
        assertThat(doc.isSane(100)).isTrue();
    }

    @Test
    void isSane_fails_when_14_digit_number_present_no_keyword() {
        // 14-digit number (not 15) must not trigger the ICE pattern
        String text = "REF: 12345678900000" + " ".repeat(81); // 14-digit ID, 100 chars total
        var doc = DocumentText.of(text, DocumentText.TextSource.TEXT_LAYER, 1);
        assertThat(doc.isSane(100)).isFalse();
    }

    @Test
    void isSane_passes_with_various_financial_keywords() {
        for (String keyword : new String[]{"Total", "Subtotal", "montant", "Invoice", "facture", "TVA", "TTC"}) {
            String text = keyword + ": 1000.00" + " ".repeat(91);
            var doc = DocumentText.of(text, DocumentText.TextSource.TEXT_LAYER, 1);
            assertThat(doc.isSane(100))
                    .as("keyword '" + keyword + "' should trigger financial marker match")
                    .isTrue();
        }
    }

    // ---- line access ---------------------------------------------------------

    @Test
    void line_access_is_1_based() {
        var doc = DocumentText.of("line1\nline2\nline3", DocumentText.TextSource.TEXT_LAYER, 1);
        assertThat(doc.line(1)).isEqualTo("line1");
        assertThat(doc.line(3)).isEqualTo("line3");
    }

    @Test
    void line_returns_empty_for_out_of_range() {
        var doc = DocumentText.of("only one line", DocumentText.TextSource.TEXT_LAYER, 1);
        assertThat(doc.line(0)).isEmpty();
        assertThat(doc.line(2)).isEmpty();
    }

    @Test
    void lineExists_returns_true_for_valid_range() {
        var doc = DocumentText.of("a\nb\nc", DocumentText.TextSource.TEXT_LAYER, 1);
        assertThat(doc.lineExists(1)).isTrue();
        assertThat(doc.lineExists(3)).isTrue();
        assertThat(doc.lineExists(0)).isFalse();
        assertThat(doc.lineExists(4)).isFalse();
    }
}
