package io.docflow.core.legacy.anonymise;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A-2: MappingAnonymiser two-phase PII anonymiser.
 * Phase 1: base Anonymiser (IBAN, VAT, DATE, AMOUNT with decimal/sep required, etc.)
 * Phase 2: BIC, company names, NL postcodes, mixed-alnum serial numbers.
 */
class MappingAnonymiserTest {

    // ── AMOUNT fix (bare integers must NOT be tokenised) ──────────────────────

    @Test
    void amount_with_decimal_is_tokenised() {
        var anon = new MappingAnonymiser();
        var r = anon.anonymise("Exclusief BTW 593,36");
        assertThat(r.text()).doesNotContain("593,36");
        assertThat(r.text()).contains("AMOUNT_");
    }

    @Test
    void amount_with_thousands_sep_is_tokenised() {
        var anon = new MappingAnonymiser();
        var r = anon.anonymise("Totaal 12 300,00 DH");
        assertThat(r.text()).doesNotContain("12 300");
        assertThat(r.text()).contains("AMOUNT_");
    }

    @Test
    void bare_integer_21_not_tokenised() {
        var anon = new MappingAnonymiser();
        var r = anon.anonymise("BTW 21%");
        assertThat(r.text()).contains("21");
        assertThat(r.text()).doesNotContain("AMOUNT_");
    }

    @Test
    void nine_digit_reference_not_split_into_amounts() {
        // "993548900" must remain as-is, not split into three AMOUNT tokens
        var anon = new MappingAnonymiser();
        var r = anon.anonymise("Ref 993548900");
        assertThat(r.text()).contains("993548900");
        assertThat(r.text()).doesNotContain("AMOUNT_");
    }

    @Test
    void three_digit_code_followed_by_letters_not_tokenised() {
        // "3DS" must stay "3DS" — the "3" must not become AMOUNT_n
        var anon = new MappingAnonymiser();
        var r = anon.anonymise("Artikel 3DS model");
        assertThat(r.text()).contains("3DS");
        assertThat(r.text()).doesNotContain("AMOUNT_");
    }

    // ── Phase-2: BIC codes ────────────────────────────────────────────────────

    @Test
    void bic_code_is_tokenised() {
        var anon = new MappingAnonymiser();
        var r = anon.anonymise("BIC: INGBNL2A");
        assertThat(r.text()).doesNotContain("INGBNL2A");
        assertThat(r.text()).contains("ID_");
        assertThat(r.tokenMap()).containsValue("INGBNL2A");
    }

    @Test
    void bic_with_branch_code_is_tokenised() {
        var anon = new MappingAnonymiser();
        var r = anon.anonymise("BIC RABONL2UASD");
        assertThat(r.text()).doesNotContain("RABONL2UASD");
        assertThat(r.text()).contains("ID_");
    }

    // ── Phase-2: company names ────────────────────────────────────────────────

    @Test
    void dutch_bv_company_name_is_tokenised() {
        var anon = new MappingAnonymiser();
        var r = anon.anonymise("Leverancier: Coolblue B.V.");
        assertThat(r.text()).doesNotContain("Coolblue");
        assertThat(r.text()).contains("NAME_");
        assertThat(r.tokenMap()).containsValue("Coolblue B.V.");
    }

    @Test
    void french_sarl_company_name_is_tokenised() {
        var anon = new MappingAnonymiser();
        var r = anon.anonymise("Fournisseur: Atlas Trading SARL");
        assertThat(r.text()).doesNotContain("Atlas Trading");
        assertThat(r.text()).contains("NAME_");
    }

    // ── Phase-2: serial numbers ───────────────────────────────────────────────

    @Test
    void mixed_alnum_serial_is_tokenised() {
        var anon = new MappingAnonymiser();
        var r = anon.anonymise("Ref: SDMPP373MPP15");
        assertThat(r.text()).doesNotContain("SDMPP373MPP15");
        assertThat(r.text()).contains("ID_");
        assertThat(r.tokenMap()).containsValue("SDMPP373MPP15");
    }

    @Test
    void pure_uppercase_letters_not_tokenised_as_serial() {
        // "TOTAL" is 5 letters, too short and pure alpha — not a serial
        var anon = new MappingAnonymiser();
        var r = anon.anonymise("Montant TOTAL");
        assertThat(r.text()).contains("TOTAL");
    }

    // ── Phase-2: NL postcodes ─────────────────────────────────────────────────

    @Test
    void nl_postcode_is_tokenised() {
        var anon = new MappingAnonymiser();
        var r = anon.anonymise("Adres: Coolstraat 12, 3012 HB Rotterdam");
        assertThat(r.text()).doesNotContain("3012 HB");
        assertThat(r.text()).contains("ID_");
    }

    // ── extractResultValues (Phase-1 value-driven) ────────────────────────────

    @Test
    void extract_result_values_returns_text_values() {
        String resultText = "Leverancier naam: Coolblue B.V.\nKlant naam: Pino Bluebird\nTotaal: 593,36";
        var values = MappingAnonymiser.extractResultValues(resultText);
        assertThat(values).contains("Coolblue B.V.");
        assertThat(values).contains("Pino Bluebird");
        // "593,36" is structural (amount) → excluded
        assertThat(values).doesNotContain("593,36");
    }

    @Test
    void extract_result_values_excludes_iban() {
        String resultText = "IBAN: NL50INGB0001234567";
        var values = MappingAnonymiser.extractResultValues(resultText);
        assertThat(values).doesNotContain("NL50INGB0001234567");
    }

    @Test
    void extract_result_values_excludes_dates() {
        String resultText = "Datum: 19-04-2014";
        var values = MappingAnonymiser.extractResultValues(resultText);
        assertThat(values).doesNotContain("19-04-2014");
    }

    // ── Full document round-trip ──────────────────────────────────────────────

    @Test
    void full_pii_stripped_from_coolblue_style_document() {
        String resultText =
            "Leverancier naam: Coolblue B.V.\n" +
            "Klant naam: Pino Bluebird\n" +
            "Factuuradres: Sessamestreet 32\n" +
            "Datum: 19-04-2014\n" +
            "IBAN: NL50INGB0001234567\n" +
            "BIC: INGBNL2A\n" +
            "Referentie: SDMPP373MPP15\n" +
            "Totaal: 593,36\n";

        Set<String> known = MappingAnonymiser.extractResultValues(resultText);
        // known should include names and addresses but NOT structural values
        assertThat(known).contains("Coolblue B.V.");
        assertThat(known).contains("Pino Bluebird");
        assertThat(known).contains("Sessamestreet 32");
        assertThat(known).doesNotContain("NL50INGB0001234567");
        assertThat(known).doesNotContain("19-04-2014");

        AnonymisedText anon = MappingAnonymiser.anonymisePii(resultText, known);

        // No sensitive string must remain
        assertThat(anon.text()).doesNotContain("Coolblue");
        assertThat(anon.text()).doesNotContain("Pino Bluebird");
        assertThat(anon.text()).doesNotContain("Sessamestreet");
        assertThat(anon.text()).doesNotContain("NL50INGB");
        assertThat(anon.text()).doesNotContain("INGBNL2A");
        assertThat(anon.text()).doesNotContain("SDMPP373MPP15");
        assertThat(anon.text()).doesNotContain("593,36");
        assertThat(anon.text()).doesNotContain("19-04-2014");
    }

    @Test
    void same_value_reuses_token_across_source_and_result() {
        String combined = "Leverancier: Coolblue B.V.\n##\nLeverancier naam: Coolblue B.V.";
        Set<String> known = MappingAnonymiser.extractResultValues(
            "Leverancier naam: Coolblue B.V.");
        AnonymisedText anon = MappingAnonymiser.anonymisePii(combined, known);
        // Coolblue B.V. must have been replaced with the same token both times
        String text = anon.text();
        assertThat(text).doesNotContain("Coolblue");
        // Count how many different NAME_n tokens appear
        long distinct = anon.tokenMap().entrySet().stream()
            .filter(e -> e.getValue().equals("Coolblue B.V."))
            .count();
        assertThat(distinct).isEqualTo(1);
    }
}
