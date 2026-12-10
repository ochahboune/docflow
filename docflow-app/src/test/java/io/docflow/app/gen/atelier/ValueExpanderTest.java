package io.docflow.app.gen.atelier;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 2e — the server receives (lineText, offset), expands to the full value
 * containing that offset. Priority: id > date > percentage > amount > text fallback
 * (which strips the "Label :" prefix).
 *
 * <p>Five canonical cases from the spec:</p>
 */
class ValueExpanderTest {

    @Test
    void amount_withNbspThousandAndCommaDecimal_expandsExactly() {
        String line = "Montant TTC : 68 400,00 DH";
        int offset = line.indexOf('4');  // click on the "4" inside 400
        ValueSelection sel = ValueExpander.expandAt(line, offset);
        assertThat(sel.value()).isEqualTo("68 400,00");
        assertThat(sel.kind()).isEqualTo("amount");
    }

    @Test
    void amount_usStyle_commaThousandDotDecimal_stripsCurrencySuffix() {
        String line = "Montant TTC : 2,500.00 DH";
        int offset = line.indexOf('5');  // click on the "5" inside 500
        ValueSelection sel = ValueExpander.expandAt(line, offset);
        assertThat(sel.value()).isEqualTo("2,500.00");
        assertThat(sel.kind()).isEqualTo("amount");
    }

    @Test
    void id_facFormat_wholeSelectionNotJustYear() {
        String line = "Numéro : FAC-2026-0001";
        int offset = line.indexOf("2026");  // click inside the year
        ValueSelection sel = ValueExpander.expandAt(line, offset);
        assertThat(sel.value()).isEqualTo("FAC-2026-0001");
        assertThat(sel.kind()).isEqualTo("id");
    }

    @Test
    void date_slashFormat() {
        String line = "Date : 30/11/2026";
        int offset = line.indexOf("11");
        ValueSelection sel = ValueExpander.expandAt(line, offset);
        assertThat(sel.value()).isEqualTo("30/11/2026");
        assertThat(sel.kind()).isEqualTo("date");
    }

    @Test
    void percent_withSpace() {
        String line = "TVA : 20 %";
        int offset = line.indexOf('2');
        ValueSelection sel = ValueExpander.expandAt(line, offset);
        assertThat(sel.value()).isEqualTo("20 %");
        assertThat(sel.kind()).isEqualTo("percent");
    }

    @Test
    void textFallback_stripsLabelBeforeColon() {
        String line = "Fournisseur : Atlas Conseil SARL";
        int offset = line.indexOf("Atlas");
        ValueSelection sel = ValueExpander.expandAt(line, offset);
        assertThat(sel.value()).isEqualTo("Atlas Conseil SARL");
        assertThat(sel.kind()).isEqualTo("text");
    }

    @Test
    void textFallback_noColon_takesOffsetToEOL() {
        String line = "Atlas Conseil SARL";
        int offset = 0;
        ValueSelection sel = ValueExpander.expandAt(line, offset);
        assertThat(sel.value()).isEqualTo("Atlas Conseil SARL");
        assertThat(sel.kind()).isEqualTo("text");
    }

    @Test
    void bareInteger_isNumberNotAmount() {
        // "19" without separator or decimal is a NUMBER — formatting it as an
        // amount (fr-MA "19,00") would break round-tripping of raw-typed values.
        String line = "Nombre de jours : 19";
        ValueSelection sel = ValueExpander.expandAt(line, line.indexOf("19"));
        assertThat(sel.value()).isEqualTo("19");
        assertThat(sel.kind()).isEqualTo("number");
    }

    @Test
    void extend_addsOneTokenRight() {
        String line = "Nombre de jours : 19 jours";
        ValueSelection base = ValueExpander.expandAt(line, line.indexOf("19"));
        assertThat(base.value()).isEqualTo("19");
        ValueSelection extended = ValueExpander.adjust(line, base.start(), base.end(), "extend");
        assertThat(extended.value()).isEqualTo("19 jours");
    }

    @Test
    void shrink_removesLastToken() {
        String line = "Client : Atlas Conseil SARL";
        ValueSelection base = ValueExpander.expandAt(line, line.indexOf("Atlas"));
        assertThat(base.value()).isEqualTo("Atlas Conseil SARL");
        ValueSelection shrunk = ValueExpander.adjust(line, base.start(), base.end(), "shrink");
        assertThat(shrunk.value()).isEqualTo("Atlas Conseil");
        ValueSelection shrunk2 = ValueExpander.adjust(line, shrunk.start(), shrunk.end(), "shrink");
        assertThat(shrunk2.value()).isEqualTo("Atlas");
    }
}
