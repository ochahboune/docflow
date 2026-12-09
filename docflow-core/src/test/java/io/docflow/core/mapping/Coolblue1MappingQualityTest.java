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
 * Task 2: 9/9 target fields mapped with realistic values from coolblue1 fixture.
 *
 * Rules represent what Claude would generate from the anonymised coolblue1 invoice.
 * The real MappingExtractor runs on the raw (unanonymised) fixture text.
 */
class Coolblue1MappingQualityTest {

    private static final String COOLBLUE_TEXT =
        "FACTUUR. Coolblue B.V.\n" +
        "Dat betaal ik zelf wel. Weena 664\n" +
        "3012 CN  Rotterdam\n" +
        "Nederland\n" +
        "Pino Bluebird www.tabletcenter.nl\n" +
        "Sessamestreet 32\n" +
        "1025 RX Amsterdam KvK Rotterdam 24330087\n" +
        "  BTW NL810433941B01\n" +
        "F  actuurnummer: 993548900 IBAN NL50INGB0683251309\n" +
        "K  lantnummer: 6669263 BIC INGBNL2A\n" +
        "F  actuurdatum: 19 april 2014\n" +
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
        "Totaal € 717,97 'iDEAL' op 21 april 2015 € 717,97\n" +
        "\n" +
        "Printen? Niet nodig. Je kunt je factuur altijd terugvinden in je mail of in je Mijn Coolblue-account.\n" +
        "Alles voor een glimlach.";

    // 9 rules as Claude would emit given the anonymised coolblue1 invoice
    private static final List<MappingField> FIELDS = List.of(
        new MappingField("leverancier",  "FACTUUR\\.",            MappingField.PositionRule.SAME_LINE,  null,                              "string", false),
        new MappingField("klant",        "Nederland",             MappingField.PositionRule.NEXT_LINE,  "^([A-Za-z]+ [A-Za-z]+)",          "string", false),
        new MappingField("factuurnummer","actuurnummer",          MappingField.PositionRule.SAME_LINE,  "(\\d+)",                          "string", true),
        new MappingField("klantnummer",  "lantnummer",            MappingField.PositionRule.SAME_LINE,  "(\\d+)",                          "string", true),
        new MappingField("date_facture", "actuurdatum",           MappingField.PositionRule.SAME_LINE,  "(\\d{1,2}\\s+\\w+\\s+\\d{4})",   "date",   true),
        new MappingField("iban",         "\\bIBAN\\b",            MappingField.PositionRule.SAME_LINE,  "([A-Z]{2}\\d{2}[A-Z0-9]+)",       "string", true),
        new MappingField("montant_ht",   "Exclusief.{0,5}BTW",   MappingField.PositionRule.SAME_LINE,  "[€]\\s*([\\d.,]+)",               "number", true),
        new MappingField("tva",          "BTW\\s+21%",            MappingField.PositionRule.SAME_LINE,  "[€]\\s*([\\d.,]+)",               "number", true),
        new MappingField("montant_ttc",  "^Totaal",               MappingField.PositionRule.SAME_LINE,  "[€]\\s*([\\d.,]+)",               "number", true)
    );

    @Test
    void nine_of_nine_fields_extracted_from_coolblue1() {
        MappingDefinition mapping = new MappingDefinition("COOL001", "TEXT_1", FIELDS, null);
        MappingExtractor extractor = new MappingExtractor();
        DocumentText doc = DocumentText.of(COOLBLUE_TEXT, DocumentText.TextSource.TEXT_LAYER, 1);

        ExtractionResult result = extractor.extract(mapping, doc);
        Map<String, FieldValue> fields = result.fields();

        // All 9 fields must have non-null values
        long mapped = fields.values().stream().filter(fv -> fv.value() != null).count();
        assertThat(mapped).as("score denominator = 9").isEqualTo(9);

        // Key monetary values
        assertThat(fields.get("montant_ht").asDecimal())
            .as("montant_ht").isEqualByComparingTo(new BigDecimal("593.36"));
        assertThat(fields.get("tva").asDecimal())
            .as("tva").isEqualByComparingTo(new BigDecimal("124.61"));
        assertThat(fields.get("montant_ttc").asDecimal())
            .as("montant_ttc").isEqualByComparingTo(new BigDecimal("717.97"));

        // ISO date (requires ValueParser.normalizeDate to output yyyy-MM-dd)
        assertThat(fields.get("date_facture").asString())
            .as("date_facture ISO").isEqualTo("2014-04-19");
    }
}
