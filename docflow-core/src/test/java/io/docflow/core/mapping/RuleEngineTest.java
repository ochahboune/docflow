package io.docflow.core.mapping;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests the exact rules reported to produce 0/9 on build 6d4882c.
 * Each test is RED before the engine fix, GREEN after.
 *
 * Rule format used by the generator: single pattern serves as both anchor
 * and valuePattern. The anchor regex consumes the label+value together;
 * the capture group in the valuePattern must still return the value
 * even though rawText (after-anchor) no longer contains the label.
 */
class RuleEngineTest {

    // Actual PDFBox output from coolblue1.pdf (sortByPosition=true + joinSplitLetters).
    private static final String COOLBLUE_TEXT =
        "FACTUUR. Coolblue B.V.\n" +
        "Dat betaal ik zelf wel. Weena 664\n" +
        "3012 CN  Rotterdam\n" +
        "Nederland\n" +
        "Pino Bluebird www.tabletcenter.nl\n" +
        "Sessamestreet 32\n" +
        "1025 RX Amsterdam KvK Rotterdam 24330087\n" +
        "  BTW NL810433941B01\n" +
        "Factuurnummer: 993548900 IBAN NL50INGB0683251309\n" +
        "Klantnummer: 6669263 BIC INGBNL2A\n" +
        "Factuurdatum: 19 april 2014\n" +
        "Ordernummer: 12572103\n" +
        "Orderdatum: 18 april 2014\n" +
        "\n" +
        "Artikel Aantal Prijs per stuk BTW Prijs incl. BTW\n" +
        "Apple iPad Air Wifi 16 GB Zilver 1 € 399,00 21% € 399,00\n" +
        "Incl. Thuiskopieheffing: Thuiskopie €3.50 1 21% € 4,24\n" +
        "Serienummer: SDMPP373MPP15\n" +
        "Decoded Leather Slim Cover Apple iPad Air 2 Zwart 1 € 69,99 21% € 69,99\n" +
        "Nintendo 3DS XL Wit + Blauw 1 € 189,00 21% € 189,00\n" +
        "Nintendo AC-adapter 1 € 14,99 21% € 14,99\n" +
        "Mario Kart 7 3DS 1 € 44,99 21% € 44,99\n" +
        "Exclusief BTW € 593,36 Subtotaal € 717,97\n" +
        "BTW 21% € 124,61\n" +
        "Totaal € 717,97\n" +
        "Totaal € 717,97 ''iDEAL'' op 21 april 2015 € 717,97\n";

    private final MappingExtractor extractor = new MappingExtractor();

    private DocumentText doc() {
        return DocumentText.of(COOLBLUE_TEXT, DocumentText.TextSource.TEXT_LAYER, 1);
    }

    // ── 1. numero_facture ────────────────────────────────────────────────────

    @Test
    void numero_facture_extracts_993548900() {
        // Anchor = valuePattern: the whole pattern locates the line.
        // rawText after the anchor match ends PAST "993548900" → "IBAN NL50INGB0683251309".
        // VP must still return "993548900" via its capture group on the full line.
        MappingField f = new MappingField(
            "numero_facture",
            "Factuurnummer:\\s*(\\d+)",         // anchor
            MappingField.PositionRule.SAME_LINE,
            "Factuurnummer:\\s*(\\d+)",         // valuePattern = anchor
            "string", true);

        ExtractionResult r = extractor.extract(
            new MappingDefinition(null, null, List.of(f), null), doc());

        assertThat(r.fields().get("numero_facture").asString())
            .as("numero_facture; warnings=%s", r.warnings())
            .isEqualTo("993548900");
    }

    // ── 2. tva_fournisseur ───────────────────────────────────────────────────

    @Test
    void tva_fournisseur_extracts_NL810433941B01() {
        MappingField f = new MappingField(
            "tva_fournisseur",
            "BTW\\s+([A-Z]{2}\\d{9}B\\d{2})",  // anchor
            MappingField.PositionRule.SAME_LINE,
            "BTW\\s+([A-Z]{2}\\d{9}B\\d{2})",  // valuePattern = anchor
            "string", true);

        ExtractionResult r = extractor.extract(
            new MappingDefinition(null, null, List.of(f), null), doc());

        assertThat(r.fields().get("tva_fournisseur").asString())
            .as("tva_fournisseur; warnings=%s", r.warnings())
            .isEqualTo("NL810433941B01");
    }

    // ── 3. montant_ht ────────────────────────────────────────────────────────

    @Test
    void montant_ht_extracts_593_36() {
        MappingField f = new MappingField(
            "montant_ht",
            "Exclusief BTW\\s*€?\\s*(-?[\\d.]+,\\d{2})",  // anchor (€ = €)
            MappingField.PositionRule.SAME_LINE,
            "Exclusief BTW\\s*€?\\s*(-?[\\d.]+,\\d{2})",  // valuePattern = anchor
            "number", true);

        ExtractionResult r = extractor.extract(
            new MappingDefinition(null, null, List.of(f), null), doc());

        FieldValue fv = r.fields().get("montant_ht");
        assertThat(fv).as("field present; warnings=%s", r.warnings()).isNotNull();
        assertThat(fv.asDecimal())
            .as("montant_ht; warnings=%s", r.warnings())
            .isEqualByComparingTo(new BigDecimal("593.36"));
    }

    // ── 4. All three together ────────────────────────────────────────────────

    @Test
    void all_three_rules_extract_correct_values() {
        List<MappingField> fields = List.of(
            new MappingField("numero_facture",
                "Factuurnummer:\\s*(\\d+)",
                MappingField.PositionRule.SAME_LINE,
                "Factuurnummer:\\s*(\\d+)", "string", true),
            new MappingField("tva_fournisseur",
                "BTW\\s+([A-Z]{2}\\d{9}B\\d{2})",
                MappingField.PositionRule.SAME_LINE,
                "BTW\\s+([A-Z]{2}\\d{9}B\\d{2})", "string", true),
            new MappingField("montant_ht",
                "Exclusief BTW\\s*€?\\s*(-?[\\d.]+,\\d{2})",
                MappingField.PositionRule.SAME_LINE,
                "Exclusief BTW\\s*€?\\s*(-?[\\d.]+,\\d{2})", "number", true)
        );

        ExtractionResult r = extractor.extract(
            new MappingDefinition(null, null, fields, null), doc());
        Map<String, FieldValue> fv = r.fields();

        long mapped = fv.values().stream().filter(v -> v.value() != null).count();
        assertThat(mapped)
            .as("3/3 must extract; warnings=%s", r.warnings())
            .isEqualTo(3);

        assertThat(fv.get("numero_facture").asString()).isEqualTo("993548900");
        assertThat(fv.get("tva_fournisseur").asString()).isEqualTo("NL810433941B01");
        assertThat(fv.get("montant_ht").asDecimal())
            .isEqualByComparingTo(new BigDecimal("593.36"));
    }
}
