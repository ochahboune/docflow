package io.docflow.app.api;

import io.docflow.app.legacy.api.MappingController;
import io.docflow.core.mapping.MappingDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue 3 — normalizeValue must use ValueParser so date and number forms
 * that differ only in representation compare equal, while text comparisons
 * are exact (case-insensitive only, no truncation).
 */
class NormalizeValueTest {

    private final MappingController controller = new MappingController(null, null, null, null);

    // Different date representations of the same date must normalize equally.
    // Currently normalizeValue("19 april 2014") = "19 april 2014" (BigDecimal fails → toLowerCase)
    // while normalizeValue("2014-04-19") = "2014-04-19" → they differ → RED.
    @ParameterizedTest(name = "{0} == {1}")
    @CsvSource(quoteCharacter = '`', value = {
        "`19 april 2014`, 2014-04-19",
        "15/05/2024,       2024-05-15",
        "15.05.2024,       2024-05-15",
    })
    void sameDateDifferentFormats_normalizeEqual(String a, String b) {
        assertThat(controller.normalizeValue(a))
            .as("'%s' and '%s' should normalize to the same value", a, b)
            .isEqualTo(controller.normalizeValue(b));
    }

    // Text comparison must NOT truncate: "Coolblue B.V." != "Coolblue"
    @Test
    void textWithSuffix_notEqualToPrefix() {
        assertThat(controller.normalizeValue("Coolblue B.V."))
            .as("'Coolblue B.V.' must not normalize to the same value as 'Coolblue'")
            .isNotEqualTo(controller.normalizeValue("Coolblue"));
    }

    // Amount forms should still compare equal
    @ParameterizedTest(name = "{0} == {1}")
    @CsvSource(quoteCharacter = '`', value = {
        "`593,36`,  593.36",
        "`717,97`,  717.97",
        "`1.234,56`, 1234.56",
    })
    void sameAmountDifferentFormats_normalizeEqual(String a, String b) {
        assertThat(controller.normalizeValue(a))
            .as("'%s' and '%s' should normalize to the same amount", a, b)
            .isEqualTo(controller.normalizeValue(b));
    }
}
