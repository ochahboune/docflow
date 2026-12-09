package io.docflow.core.legacy.anonymise;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tokens must carry format hints so Claude can write precise valuePatterns.
 * DATE_N{d MMMM yyyy|nl}, AMOUNT_N{€ #.###,##}, NUM_N{9 digits}.
 * Tests are RED before the format-hint addition, GREEN after.
 */
class WhitelistTokenFormatHintTest {

    @Test
    void date_token_carries_dutch_long_form_hint() {
        WhitelistAnonymiser anon = new WhitelistAnonymiser("Factuurdatum: 19 april 2014");
        AnonymisedText result = anon.anonymise("Factuurdatum: 19 april 2014");

        // Token should include format hint containing MMMM and nl
        assertThat(result.text())
            .as("token must carry format hint, not just 'DATE_1'")
            .contains("DATE_1{");
        assertThat(result.text())
            .as("hint must name the month-name part (MMMM)")
            .contains("MMMM");
        assertThat(result.text())
            .as("hint must name the locale (nl for Dutch month names)")
            .contains("nl");
    }

    @Test
    void amount_token_carries_euro_comma_hint() {
        WhitelistAnonymiser anon = new WhitelistAnonymiser("Totaal: € 717,97");
        AnonymisedText result = anon.anonymise("Totaal: € 717,97");

        assertThat(result.text())
            .as("token must carry format hint")
            .contains("AMOUNT_1{");
        assertThat(result.text())
            .as("hint must include euro symbol")
            .contains("€");
    }

    @Test
    void num_token_carries_digit_count_hint() {
        WhitelistAnonymiser anon = new WhitelistAnonymiser("Factuurnummer: 993548900");
        AnonymisedText result = anon.anonymise("Factuurnummer: 993548900");

        assertThat(result.text())
            .as("token must carry digit-count hint")
            .contains("NUM_1{");
        assertThat(result.text())
            .as("hint must name digit count")
            .contains("digits");
    }

    @Test
    void hinted_token_in_text_is_preserved_through_word_pass() {
        // Verify that a format hint containing spaces is NOT split by the word-whitelist pass
        // "19 april 2014" → DATE_1{d MMMM yyyy|nl} — the spaces inside {} must survive
        WhitelistAnonymiser anon = new WhitelistAnonymiser("datum: 19 april 2014");
        AnonymisedText result = anon.anonymise("datum: 19 april 2014");

        assertThat(result.text())
            .as("token placeholder must not be split into fragments by the word-whitelist pass")
            .doesNotContain("TEXT_"); // "MMMM" and "yyyy|nl}" must not become TEXT tokens
        assertThat(result.text())
            .as("exactly one DATE token must be present")
            .contains("DATE_1{");
    }

    @Test
    void amount_hint_comma_not_split_by_word_tokenizer() {
        // AMOUNT_1{€ #.###,##} contains a comma inside {}; the word tokenizer splits on commas.
        // The placeholder must be matched as a single unit before the comma split kicks in.
        WhitelistAnonymiser anon = new WhitelistAnonymiser("totaal: € 399,00 en € 69,99");
        AnonymisedText result = anon.anonymise("totaal: € 399,00 en € 69,99");

        assertThat(result.text())
            .as("first amount token must be intact")
            .containsPattern("AMOUNT_\\d+\\{[^}]+\\}");
        assertThat(result.text())
            .as("no raw amounts should remain")
            .doesNotContain("399,00")
            .doesNotContain("69,99");
    }
}
