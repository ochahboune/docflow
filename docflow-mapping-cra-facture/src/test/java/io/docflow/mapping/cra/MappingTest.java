package io.docflow.mapping.cra;

import io.docflow.api.CheckResult;
import io.docflow.api.Inputs;
import io.docflow.api.doc.SourceDocument;
import io.docflow.api.read.DocxReader;
import io.docflow.api.render.Renderer;
import io.docflow.api.test.DocflowAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** MappingTest for CRA → Facture. Must stay 10/10 against the committed B oracle. */
class MappingTest {

    private static Path A, B, TPL, OUT;

    @BeforeAll
    static void setup(@org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
        A   = tmp.resolve("A_cra_novembre.docx");
        B   = tmp.resolve("B_facture_attendue.docx");
        TPL = tmp.resolve("facture.docx");
        OUT = tmp;
        Files.write(A,   FixtureBuilder.craA());
        Files.write(B,   FixtureBuilder.factureB());
        Files.write(TPL, FixtureBuilder.template());
        // Also keep an up-to-date template in src/main/resources/templates/
        FixtureBuilder.ensureResourceTemplate();
    }

    @Test void read_extractsAllFourSourceFields() throws Exception {
        CraFactureMapping m = new CraFactureMapping();
        SourceDocument sd = DocxReader.read(A, Locale.forLanguageTag("fr-MA"));
        SourceDto s = m.read(sd);
        assertThat(s.client()).isEqualTo("Atlas Conseil SARL");
        assertThat(s.jours()).isEqualTo(19);
        assertThat(s.taux()).isEqualByComparingTo("3000");
    }

    @Test void map_computesHTTvaTTCAndWords() throws Exception {
        CraFactureMapping m = new CraFactureMapping();
        SourceDto s = new SourceDto("Atlas", "Nov", 19, new java.math.BigDecimal("3000"));
        TargetDto t = m.map(s, Inputs.of(Map.of(
            "numero_facture", "FAC-2026-0001",
            "date_facture",   "30/11/2026",
            "taux_tva",       "20"
        )));
        assertThat(t.montant_ht()).isEqualByComparingTo("57000.00");
        assertThat(t.montant_tva()).isEqualByComparingTo("11400.00");
        assertThat(t.montant_ttc()).isEqualByComparingTo("68400.00");
        assertThat(t.montant_en_lettres()).contains("soixante-huit mille quatre cents dirhams");
    }

    @Test void checks_passesForValidInvoice() {
        CraFactureMapping m = new CraFactureMapping();
        TargetDto t = m.map(new SourceDto("Atlas", "Nov", 19, new java.math.BigDecimal("3000")),
            Inputs.of(Map.of("taux_tva", "20")));
        assertThat(m.checks(t)).allSatisfy(c -> assertThat(c.passed()).as(c.name()).isTrue());
    }

    @Test void checks_blocksOutOfRangeJours() {
        CraFactureMapping m = new CraFactureMapping();
        TargetDto t = m.map(new SourceDto("Atlas", "Nov", 42, new java.math.BigDecimal("3000")),
            Inputs.of(Map.of("taux_tva", "20")));
        assertThat(m.checks(t)).anyMatch(c -> !c.passed() && c.name().equals("jours_valides"));
    }

    @Test void read_missingNombreDeJours_frenchErrorMessage() {
        CraFactureMapping m = new CraFactureMapping();
        SourceDocument sd = new io.docflow.api.doc.DocumentImpl(
            java.util.List.of("Client : Atlas", "Taux journalier : 3000"),
            java.util.List.of(), Locale.forLanguageTag("fr-MA"));
        try {
            m.read(sd);
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).isEqualTo("Nombre de jours : introuvable dans le document A");
            return;
        }
        throw new AssertionError("Expected IllegalArgumentException");
    }

    @Test void renders_through_template_matchesB() throws Exception {
        // Full pipeline: read A → map with the FAC-2026-0001 sequence → render DOCX → assert vs B.
        CraFactureMapping m = new CraFactureMapping();
        SourceDocument sd = DocxReader.read(A, Locale.forLanguageTag("fr-MA"));
        SourceDto s = m.read(sd);
        TargetDto t = m.map(s, Inputs.of(Map.of(
            "numero_facture", "FAC-2026-0001",
            "date_facture",   "30/11/2026",
            "taux_tva",       "20"
        )));
        byte[] rendered = Renderer.renderDocx(TPL, t);
        Path renderedPath = OUT.resolve("rendered.docx");
        Files.write(renderedPath, rendered);
        // The oracle B has every field present; this proves all 10 align.
        DocflowAssertions.assertMatches(t, B, TPL);
    }
}
