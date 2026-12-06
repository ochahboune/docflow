package io.docflow.core.values;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class ValueParserTest {

    // ---- Number formats (oracle: TestD_NumbersDates) -------------------------

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(quoteCharacter = '`', value = {
        "`12 300,00`,     12300.00",
        "`12.300,00`,     12300.00",
        "`12,300.00`,     12300.00",
        "12300,           12300",
        "`12 300,00 DH`,  12300.00",
        "1234.56,         1234.56",
        "`1234,56`,       1234.56",
        "-1234.56,        -1234.56",
        "-500,            -500",
        "`1234,567.89`,   1234567.89",
    })
    void numberFormats(String input, String expected) {
        BigDecimal result = ValueParser.parseNumber(input);
        assertThat(result).isNotNull();
        assertThat(result).isEqualByComparingTo(new BigDecimal(expected));
    }

    // Q-5: currency prefix symbols (€, $, £) must be stripped before parsing
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(quoteCharacter = '`', value = {
        "`€ 593,36`,   593.36",
        "`€593,36`,    593.36",
        "`$ 1,234.56`, 1234.56",
        "`£ 100.00`,   100.00",
    })
    void currencyPrefixStripped(String input, String expected) {
        BigDecimal result = ValueParser.parseNumber(input);
        assertThat(result).isNotNull();
        assertThat(result).isEqualByComparingTo(new BigDecimal(expected));
    }

    @Test
    void integerInput() {
        assertThat(ValueParser.parseNumber(12300)).isEqualByComparingTo(new BigDecimal("12300"));
    }

    @Test
    void floatInput() {
        assertThat(ValueParser.parseNumber(12300.5)).isEqualByComparingTo(new BigDecimal("12300.5"));
    }

    @Test
    void negativeFloat() {
        assertThat(ValueParser.parseNumber(-99.99)).isEqualByComparingTo(new BigDecimal("-99.99"));
    }

    @Test
    void nullReturnsNull() {
        assertThat(ValueParser.parseNumber(null)).isNull();
    }

    @Test
    void nonNumericReturnsNull() {
        assertThat(ValueParser.parseNumber("not-a-number")).isNull();
    }

    // ---- Tolerance (oracle: TestD_NumbersDates.test_D3_*) --------------------

    @Test
    void withinTolerancePasses() {
        BigDecimal a = new BigDecimal("100.004");
        BigDecimal b = new BigDecimal("100.010");
        assertThat(ValueParser.approxEqual(a, b)).isTrue();
    }

    @Test
    void beyondToleranceFails() {
        BigDecimal a = new BigDecimal("100");
        BigDecimal b = new BigDecimal("101");
        assertThat(ValueParser.approxEqual(a, b)).isFalse();
    }

    @Test
    void moroccanVatRounding() {
        // 1234.56 + 246.91 = 1481.47 (within 0.01)
        BigDecimal subtotal = new BigDecimal("1234.56");
        BigDecimal tax      = new BigDecimal("246.91");
        BigDecimal total    = new BigDecimal("1481.47");
        assertThat(ValueParser.approxEqual(subtotal.add(tax), total)).isTrue();
    }

    // ---- Date formats (oracle: TestD_NumbersDates.test_D4_*) -----------------

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
        "15/05/2024,       15/05/2024",
        "15.05.2024,       15/05/2024",
        "15-05-2024,       15/05/2024",
        "2024-05-15,       15/05/2024",
        "2024/05/15,       15/05/2024",
        "15 March 2024,    15/03/2024",
        "15 march 2024,    15/03/2024",
        "15 mai 2024,      15/05/2024",
        "15 janvier 2024,  15/01/2024",
        "1 January 2024,   01/01/2024",
        "19 april 2014,    19/04/2014",
        "5 januari 2025,   05/01/2025",
        "3 maart 2023,     03/03/2023",
    })
    void dateFormats(String input, String expected) {
        assertThat(ValueParser.normalizeDate(input)).isEqualTo(expected);
    }

    @Test
    void unparseableDateReturnsNull() {
        assertThat(ValueParser.normalizeDate("NOTADATE")).isNull();
        assertThat(ValueParser.normalizeDate("")).isNull();
        assertThat(ValueParser.normalizeDate(null)).isNull();
    }
}
