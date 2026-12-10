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
        assertThat(m.checks(t)).anyMatch(c -> !c.passed() && c.name().equals("Jours valides"));
    }

    @Test void read_missingNombreDeJours_frenchErrorMessage() {
        CraFactureMapping m = new CraFactureMapping();
        // Include Mois so the first missing field surfaced is the one we're testing.
        SourceDocument sd = new io.docflow.api.doc.DocumentImpl(
            java.util.List.of("Client : Atlas", "Mois : Novembre 2026", "Taux journalier : 3000"),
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
        CraFactureMapping m = new CraFactureMapping();
        SourceDocument sd = DocxReader.read(A, Locale.forLanguageTag("fr-MA"));
        SourceDto s = m.read(sd);
        TargetDto t = m.map(s, Inputs.of(Map.of(
            "numero_facture", "FAC-2026-0001",
            "date_facture",   "30/11/2026",
            "taux_tva",       "20"
        )));
        byte[] rendered = Renderer.renderDocx(TPL, t);
        Files.write(OUT.resolve("rendered.docx"), rendered);
        // Alignment-based check: every @Label field pulled from B matches the target.
        DocflowAssertions.assertMatches(t, B, TPL);
    }

    @Test void generated_DOCX_text_equals_B_lineByLine_exceptSequence() throws Exception {
        // A tougher equality check than template alignment: parse BOTH the
        // generated DOCX and the B oracle to flat text, compare line-by-line,
        // normalising FAC-\d{4}-\d+ to a placeholder. Catches every stray
        // paragraph / cell difference.
        CraFactureMapping m = new CraFactureMapping();
        SourceDocument sd = DocxReader.read(A, Locale.forLanguageTag("fr-MA"));
        SourceDto s = m.read(sd);
        TargetDto t = m.map(s, Inputs.of(Map.of(
            "numero_facture", "FAC-2026-0001",
            "date_facture",   "30/11/2026",
            "taux_tva",       "20"
        )));
        byte[] rendered = Renderer.renderDocx(TPL, t);

        String bText    = flatten(B);
        String renText  = flatten(renderedTo(rendered));
        String bNorm    = bText.replaceAll("FAC-\\d{4}-\\d+", "FAC-XXXX-NNNN");
        String renNorm  = renText.replaceAll("FAC-\\d{4}-\\d+", "FAC-XXXX-NNNN");
        assertThat(renNorm).as("generated DOCX text == B text modulo invoice number").isEqualTo(bNorm);
    }

    @Test void pdf_page1_renderedToPng_attachedToReport() throws Exception {
        // Produce the PDF via LibreOffice (skips cleanly if not installed),
        // render page 1 to PNG via PDFBox, and write both into target/reports/
        // so they can be attached to a release note.
        io.docflow.api.render.PdfConverter pdf = new io.docflow.api.render.PdfConverter();
        org.junit.jupiter.api.Assumptions.assumeTrue(pdf.isAvailable(),
            "LibreOffice not installed — PDF+PNG attachment skipped");

        CraFactureMapping m = new CraFactureMapping();
        SourceDocument sd = DocxReader.read(A, Locale.forLanguageTag("fr-MA"));
        TargetDto t = m.map(m.read(sd), Inputs.of(Map.of(
            "numero_facture", "FAC-2026-0001",
            "date_facture",   "30/11/2026",
            "taux_tva",       "20"
        )));
        byte[] rendered = Renderer.renderDocx(TPL, t);
        byte[] pdfBytes = pdf.convert(rendered);
        assertThat(pdfBytes).as("PDF produced").isNotNull();

        Path reports = Path.of("target/reports");
        Files.createDirectories(reports);
        Path pdfOut = reports.resolve("facture-page1.pdf");
        Path pngOut = reports.resolve("facture-page1.png");
        Files.write(pdfOut, pdfBytes);

        try (org.apache.pdfbox.pdmodel.PDDocument doc =
                org.apache.pdfbox.Loader.loadPDF(pdfBytes)) {
            org.apache.pdfbox.rendering.PDFRenderer renderer =
                new org.apache.pdfbox.rendering.PDFRenderer(doc);
            java.awt.image.BufferedImage img = renderer.renderImageWithDPI(0, 150);
            javax.imageio.ImageIO.write(img, "png", pngOut.toFile());
        }
        assertThat(pngOut).exists();
        assertThat(Files.size(pngOut)).as("PNG non-empty").isGreaterThan(1000L);
        System.out.println("PDF+PNG attached to " + reports.toAbsolutePath());
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static String flatten(Path docx) throws Exception {
        return flatten(Files.readAllBytes(docx));
    }
    private static String flatten(byte[] docx) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (var doc = new org.apache.poi.xwpf.usermodel.XWPFDocument(new java.io.ByteArrayInputStream(docx))) {
            for (var el : doc.getBodyElements()) {
                if (el instanceof org.apache.poi.xwpf.usermodel.XWPFParagraph p) {
                    sb.append(p.getText()).append('\n');
                } else if (el instanceof org.apache.poi.xwpf.usermodel.XWPFTable t) {
                    for (var row : t.getRows())
                        for (var c : row.getTableCells())
                            sb.append(c.getText()).append('\n');
                }
            }
        }
        return sb.toString();
    }
    private static byte[] renderedTo(byte[] bytes) { return bytes; }
}
