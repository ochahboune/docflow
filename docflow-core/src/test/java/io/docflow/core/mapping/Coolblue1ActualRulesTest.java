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
 * Verifies that MappingExtractor handles valuePatterns that include the anchor
 * label — the form Claude naturally generates for SAME_LINE fields.
 *
 * Example: anchor="Factuurnummer:", valuePattern="Factuurnummer:\s*(\d+)"
 * Before fix: pattern applied to after-anchor text "993548900 IBAN …" → no match.
 * After fix:  pattern tried on the full line "Factuurnummer: 993548900 IBAN …" → group 1 = "993548900".
 *
 * Uses the actual PDFBox-extracted text from coolblue1.pdf (kerning-fixed).
 * Target values: Coolblue B.V., NL810433941B01, Pino Bluebird, 993548900,
 *                2014-04-19, 593.36, 124.61, 717.97, NL50INGB0683251309
 */
class Coolblue1ActualRulesTest {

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

    // 9 rules as Claude generates them: each valuePattern includes the anchor label.
    // Before the engine fix these all fail (pattern applied to after-anchor text which
    // no longer contains the label).  After the fix they all pass (pattern tried on
    // the full line first).
    private static final List<MappingField> CLAUDE_GENERATED_FIELDS = List.of(
        // "FACTUUR. Coolblue B.V." — VP includes "FACTUUR." prefix, captures rest of line
        new MappingField("leverancier",  "FACTUUR\\.",
            MappingField.PositionRule.SAME_LINE,
            "FACTUUR\\.\\s+(.+)",
            "string", false),

        // "  BTW NL810433941B01" — VP includes "BTW " prefix
        new MappingField("btw_nummer",   "\\bBTW\\b",
            MappingField.PositionRule.SAME_LINE,
            "BTW\\s+([A-Z]{2}[0-9A-Z]+)",
            "string", false),

        // "Pino Bluebird www.tabletcenter.nl" — VP is anchored at start of full line
        new MappingField("klant",        "Pino",
            MappingField.PositionRule.SAME_LINE,
            "^(Pino\\s+[A-Za-z]+)",
            "string", false),

        // "Factuurnummer: 993548900 IBAN …" — VP includes "Factuurnummer:" prefix
        new MappingField("factuurnummer","Factuurnummer:",
            MappingField.PositionRule.SAME_LINE,
            "Factuurnummer:\\s*(\\d+)",
            "string", true),

        // "Factuurdatum: 19 april 2014" — VP includes label
        new MappingField("date_facture", "Factuurdatum:",
            MappingField.PositionRule.SAME_LINE,
            "Factuurdatum:\\s*(\\d{1,2}\\s+\\w+\\s+\\d{4})",
            "date", true),

        // "… IBAN NL50INGB0683251309" — VP includes "IBAN " prefix
        new MappingField("iban",         "\\bIBAN\\b",
            MappingField.PositionRule.SAME_LINE,
            "IBAN\\s+([A-Z]{2}\\d{2}[A-Z0-9]+)",
            "string", true),

        // "Exclusief BTW € 593,36 …" — VP includes label
        new MappingField("montant_ht",   "Exclusief BTW",
            MappingField.PositionRule.SAME_LINE,
            "Exclusief BTW\\s+€\\s*([\\d,]+)",
            "number", true),

        // "BTW 21% € 124,61" — VP includes label
        new MappingField("tva",          "BTW 21%",
            MappingField.PositionRule.SAME_LINE,
            "BTW 21%\\s+€\\s*([\\d,]+)",
            "number", true),

        // "Totaal € 717,97" — VP includes "Totaal " prefix
        new MappingField("montant_ttc",  "^Totaal",
            MappingField.PositionRule.SAME_LINE,
            "Totaal\\s+€\\s*([\\d,]+)",
            "number", true)
    );

    @Test
    void nine_of_nine_claude_generated_rules_extract_values() {
        MappingDefinition mapping = new MappingDefinition(
            "COOL001", "Coolblue B.V.", CLAUDE_GENERATED_FIELDS, null);
        MappingExtractor extractor = new MappingExtractor();
        DocumentText doc = DocumentText.of(COOLBLUE_TEXT,
            DocumentText.TextSource.TEXT_LAYER, 1);

        ExtractionResult result = extractor.extract(mapping, doc);
        Map<String, FieldValue> fields = result.fields();

        // All 9 must have a non-null value
        long mapped = fields.values().stream().filter(fv -> fv.value() != null).count();
        assertThat(mapped)
            .as("9/9 fields must be extracted; warnings = %s", result.warnings())
            .isEqualTo(9);

        assertThat(fields.get("leverancier").asString()).isEqualTo("Coolblue B.V.");
        assertThat(fields.get("btw_nummer").asString()).isEqualTo("NL810433941B01");
        assertThat(fields.get("klant").asString()).isEqualTo("Pino Bluebird");
        assertThat(fields.get("factuurnummer").asString()).isEqualTo("993548900");
        assertThat(fields.get("date_facture").asString()).isEqualTo("2014-04-19");
        assertThat(fields.get("iban").asString()).isEqualTo("NL50INGB0683251309");
        assertThat(fields.get("montant_ht").asDecimal())
            .isEqualByComparingTo(new BigDecimal("593.36"));
        assertThat(fields.get("tva").asDecimal())
            .isEqualByComparingTo(new BigDecimal("124.61"));
        assertThat(fields.get("montant_ttc").asDecimal())
            .isEqualByComparingTo(new BigDecimal("717.97"));
    }
}
