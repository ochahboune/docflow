package io.docflow.core.legacy.anonymise;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue 2a — AMOUNT_PAT must not corrupt an existing DATE token.
 *
 * Structural patterns run in order: DATE_PAT fires first, replacing
 * "2014-04-19" with "DATE_1". AMOUNT_PAT then runs on the modified text
 * "DATE_1,593,36". Without \b the thousands-format branch matches
 * "1,593,36" (1 is the last digit of DATE_1) and produces "DATE_AMOUNT_1".
 * With \b the match is blocked because "_" is \w and there is no word
 * boundary before the "1".
 */
class WhitelistAmountPatTest {

    @Test
    void amount_pat_does_not_corrupt_date_token() {
        // "2014-04-19,593,36" → after DATE_PAT: "DATE_1,593,36"
        // Before fix: AMOUNT_PAT matches "1,593,36" → result contains "DATE_AMOUNT"
        // After fix:  "DATE_1" is preserved, "593,36" becomes "AMOUNT_1"
        WhitelistAnonymiser anon = new WhitelistAnonymiser("2014-04-19,593,36");
        AnonymisedText result = anon.anonymise("2014-04-19,593,36");
        assertThat(result.text())
            .as("DATE token must not be corrupted into DATE_AMOUNT by the AMOUNT_PAT")
            .doesNotContain("DATE_AMOUNT");
        assertThat(result.text())
            .as("date must still be tokenised as DATE_1")
            .contains("DATE_1");
    }

    @Test
    void amount_still_tokenised_after_fix() {
        // The amount "593,36" must still be replaced with an AMOUNT token
        WhitelistAnonymiser anon = new WhitelistAnonymiser("bedrag: 593,36");
        AnonymisedText result = anon.anonymise("bedrag: 593,36");
        assertThat(result.text())
            .as("'593,36' must still be replaced with an AMOUNT token")
            .contains("AMOUNT_");
        assertThat(result.text()).doesNotContain("593,36");
    }
}
