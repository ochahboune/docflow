package io.docflow.core.mapping;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.ProcessingPath;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MappingExtractorTest {

    private static DocumentText doc(String... lines) {
        return DocumentText.of(String.join("\n", lines),
                DocumentText.TextSource.TEXT_LAYER, 1);
    }

    private final MappingExtractor extractor = new MappingExtractor();

    @Test
    void same_line_extracts_value_after_anchor() {
        MappingField field = new MappingField(
            "total", "Total[:\\s]+", MappingField.PositionRule.SAME_LINE, null, "number", true);
        MappingDefinition mapping = new MappingDefinition("ICE001", "ACME", List.of(field), null);

        ExtractionResult result = extractor.extract(mapping,
            doc("Fournisseur: ACME", "Total: 1 200,00 DH"));

        assertThat(result.path()).isEqualTo(ProcessingPath.MAPPING);
        assertThat(result.fields().get("total").lineNo()).isEqualTo(2);
        assertThat(result.fields().get("total").asDecimal()).isEqualByComparingTo(new BigDecimal("1200.00"));
    }

    @Test
    void next_line_extracts_value_on_following_line() {
        MappingField field = new MappingField(
            "ref", "Référence", MappingField.PositionRule.NEXT_LINE, null, "string", false);
        MappingDefinition mapping = new MappingDefinition("ICE001", "ACME", List.of(field), null);

        ExtractionResult result = extractor.extract(mapping,
            doc("Référence", "INV-2024-001", "Date: 15/01/2024"));

        assertThat(result.fields().get("ref").asString()).isEqualTo("INV-2024-001");
        assertThat(result.fields().get("ref").lineNo()).isEqualTo(2);
    }

    @Test
    void block_extracts_multiple_lines_until_blank() {
        MappingField field = new MappingField(
            "address", "Adresse", MappingField.PositionRule.BLOCK, null, "string", false);
        MappingDefinition mapping = new MappingDefinition("ICE001", "ACME", List.of(field), null);

        ExtractionResult result = extractor.extract(mapping,
            doc("Adresse", "123 Rue de la Paix", "Casablanca 20000", "", "ICE: 123456789000001"));

        String address = result.fields().get("address").asString();
        assertThat(address).contains("123 Rue de la Paix");
        assertThat(address).contains("Casablanca 20000");
        assertThat(address).doesNotContain("ICE:");
    }

    @Test
    void required_field_not_found_produces_warning() {
        MappingField field = new MappingField(
            "total", "TOTAL_ABSENT", MappingField.PositionRule.SAME_LINE, null, "number", true);
        MappingDefinition mapping = new MappingDefinition("ICE001", "ACME", List.of(field), null);

        ExtractionResult result = extractor.extract(mapping, doc("Just some text"));

        assertThat(result.fields().get("total").value()).isNull();
        assertThat(result.warnings()).anyMatch(w -> w.contains("total"));
    }

    // Issue 1 — optional capturing group in valuePattern returns null from vp.group(1),
    // which caused rawText.isBlank() to throw NPE.
    @Test
    void valuePattern_optionalGroup_doesNotThrowNpe() {
        // Pattern: anchor matches, same-line rawText = "some text",
        // group 1 is optional and doesn't participate → group(1) = null → NPE before fix.
        MappingField field = new MappingField(
            "ref", "Prix", MappingField.PositionRule.SAME_LINE,
            "(\\d+)?some text", "string", false);
        MappingDefinition mapping = new MappingDefinition("S001", "Test", List.of(field), null);
        DocumentText d = DocumentText.of("Prix some text", DocumentText.TextSource.TEXT_LAYER, 1);

        // Must not throw — before fix this was NPE
        ExtractionResult result = extractor.extract(mapping, d);
        assertThat(result.fields().get("ref").value()).isNull();
    }

    @Test
    void value_pattern_refines_extracted_text() {
        // Extract only the number after "Montant:" stripping currency suffix
        MappingField field = new MappingField(
            "amount", "Montant:", MappingField.PositionRule.SAME_LINE, "(\\d[\\d\\s.,]+)", "number", true);
        MappingDefinition mapping = new MappingDefinition("ICE001", "ACME", List.of(field), null);

        ExtractionResult result = extractor.extract(mapping,
            doc("Montant: 5 000,00 DH TTC"));

        assertThat(result.fields().get("amount").asDecimal())
            .isEqualByComparingTo(new BigDecimal("5000.00"));
    }

    // ── R4: leading separator trim ────────────────────────────────────────────

    @Test
    void same_line_trims_leading_colon_separator() {
        // Anchor "Factuur" matches; remaining text is ": FAC-001" — colon must be stripped
        MappingField field = new MappingField(
            "invoice_no", "Factuur", MappingField.PositionRule.SAME_LINE, null, "string", true);
        MappingDefinition mapping = new MappingDefinition(null, null, List.of(field), null);

        ExtractionResult result = extractor.extract(mapping, doc("Factuur: FAC-001"));

        assertThat(result.fields().get("invoice_no").rawText()).isEqualTo("FAC-001");
    }

    @Test
    void same_line_trims_leading_equals_separator() {
        MappingField field = new MappingField(
            "ref", "Ref", MappingField.PositionRule.SAME_LINE, null, "string", false);
        MappingDefinition mapping = new MappingDefinition(null, null, List.of(field), null);

        ExtractionResult result = extractor.extract(mapping, doc("Ref= ABC123"));

        assertThat(result.fields().get("ref").rawText()).isEqualTo("ABC123");
    }

    @Test
    void next_line_trims_leading_separator() {
        // On next-line extraction the value line might also start with a separator
        MappingField field = new MappingField(
            "client", "Klant", MappingField.PositionRule.NEXT_LINE, null, "string", true);
        MappingDefinition mapping = new MappingDefinition(null, null, List.of(field), null);

        ExtractionResult result = extractor.extract(mapping, doc("Klant", ": Acme Corp"));

        assertThat(result.fields().get("client").rawText()).isEqualTo("Acme Corp");
    }
}
