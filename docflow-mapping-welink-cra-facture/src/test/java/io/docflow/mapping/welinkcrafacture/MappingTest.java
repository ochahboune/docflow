package io.docflow.mapping.welinkcrafacture;

import io.docflow.api.Inputs;
import io.docflow.api.doc.SourceDocument;
import io.docflow.api.read.PdfReader;
import io.docflow.api.render.Renderer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Hand-free check: runs the real mapping against the committed inputs
 * ({@code in/A_exemple.pdf}, {@code out/B_exemple.docx}) and asserts that
 * every operator-visible value in B is reproduced in the rendered DOCX.
 */
class MappingTest {

    static Path moduleRoot;
    static byte[] bBytes;
    static byte[] committedTemplate;

    @BeforeAll
    static void loadFixtures() throws Exception {
        moduleRoot = Paths.get("").toAbsolutePath();
        // When the test is invoked from the repo root, Maven runs it with
        // user.dir = module dir, so resolve relative to that.
        bBytes = Files.readAllBytes(moduleRoot.resolve("out/B_exemple.docx"));
        try (InputStream in = MappingTest.class.getResourceAsStream("/templates/welink-cra-facture.docx")) {
            assertThat(in).as("template must ship on the main classpath").isNotNull();
            committedTemplate = in.readAllBytes();
        }
    }

    // ── 1. Every template {{tag}} is a field on the generated record ─────────

    @Test
    void every_template_tag_is_a_field_on_the_generated_target() throws Exception {
        String text = flatten(committedTemplate);
        java.util.Set<String> placeholders = new java.util.TreeSet<>();
        var m = java.util.regex.Pattern.compile("\\{\\{([a-zA-Z_][a-zA-Z_0-9]*)\\}\\}").matcher(text);
        while (m.find()) placeholders.add(m.group(1));

        java.util.Set<String> recordFields = new java.util.TreeSet<>();
        for (var rc : WelinkCraFactureTarget.class.getRecordComponents()) recordFields.add(rc.getName());

        assertThat(placeholders)
            .as("every {{tag}} in the template must have a field on the generated target")
            .isSubsetOf(recordFields);
    }

    // ── 1b. October regression: real invoice FAC-2026-005 from PV_octobre ────

    /**
     * Operator's real October invoice (FAC-2026-005). Runs the mapping on
     * the actual PV_octobre.pdf and checks every operator-visible value in
     * {@code out/B_octobre.pdf} is reproduced verbatim in the rendered DOCX.
     *
     * <p>Catches three past bugs, so if any breaks this test fails loudly:</p>
     * <ul>
     *   <li>jours formatted ONCE (not {@code 21.0.0})</li>
     *   <li>date_facture default = last day of the PV's month (31/10/2026)</li>
     *   <li>date_echeance = date_facture + 60 jours (30/12/2026)</li>
     *   <li>numero_facture forced to FAC-2026-005 in the test — exercises the
     *       same code path the engine uses under its atomic sequence allocator</li>
     * </ul>
     */
    @Test
    void october_PV_produces_exactly_FAC_2026_005() throws Exception {
        WelinkCraFactureMapping m = new WelinkCraFactureMapping();
        SourceDocument sd = PdfReader.read(moduleRoot.resolve("in/PV_octobre.pdf"));

        // No date_facture in inputs → mapping must fall back to the last day
        // of the PV's month (31/10/2026). No taux either → uses the module's
        // default (2 500 DH). No taux_tva either → uses @Input default (20).
        WelinkCraFactureTarget t = m.map(m.read(sd), Inputs.of(Map.of(
            "numero_facture", "FAC-2026-005",
            "bdc",            "BDC_WIT_2026_54"
        )));

        // A read correctly:
        assertThat(t.consultant()).isEqualTo("Othmane Chahboune");
        assertThat(t.client_final()).isEqualTo("CGI Technologies et Solutions Maroc");
        assertThat(t.techno()).isEqualTo("Java/Angular");
        assertThat(t.periode()).isEqualTo("Octobre 2026");
        assertThat(t.jours()).isEqualTo("21.0");                   // (1) formatted ONCE
        assertThat(t.date_facture()).isEqualTo("31/10/2026");       // (2) last day of Oct
        assertThat(t.date_echeance()).isEqualTo("30/12/2026");      // (3) +60 jours

        // Computed amounts (21 × 2 500 HT, 20 % TVA):
        assertThat(t.montant_ht()).isEqualTo("52,500.00 DH");
        assertThat(t.montant_tva()).isEqualTo("10,500.00 DH");
        assertThat(t.montant_ttc()).isEqualTo("63,000.00 DH");
        assertThat(t.montant_ttc_fr()).isEqualTo("63 000,00 DH");
        assertThat(t.montant_en_lettres()).isEqualTo("soixante-trois mille dirhams");
        assertThat(t.numero_facture()).isEqualTo("FAC-2026-005");

        // Now render and verify every B-visible value lands in the DOCX, incl.
        // the header text-box badge.
        byte[] rendered = Renderer.renderDocx(committedTemplate, t);
        String renText = flattenIncludingTextBoxes(rendered);
        String bText   = pdfToText(moduleRoot.resolve("out/B_octobre.pdf"));

        String[] expected = {
            "FAC-2026-005",
            "31/10/2026",
            "30/12/2026",
            "Othmane Chahboune",
            "CGI Technologies et Solutions Maroc",
            "Java/Angular",
            "Octobre 2026",
            "BDC_WIT_2026_54",
            "21.0",
            "2,500.00",
            "52,500.00",
            "10,500.00",
            "63,000.00",
            "63 000,00",
            "soixante-trois mille dirhams"
        };
        for (String v : expected) {
            assertThat(bText).as("sanity: B_octobre contains \"" + v + "\"").contains(v);
            assertThat(renText).as("rendered DOCX contains \"" + v + "\"").contains(v);
        }
        // No lingering November values — easy regression tripwire if
        // date/number inference drifts.
        assertThat(renText).doesNotContain("FAC-2026-006");
        assertThat(renText).doesNotContain("51,000.00");
    }

    // ── 2. Rendering reproduces B's own values verbatim ──────────────────────

    @Test
    void rendering_from_committed_PV_reproduces_every_B_value() throws Exception {
        WelinkCraFactureMapping m = new WelinkCraFactureMapping();
        SourceDocument sd = PdfReader.read(moduleRoot.resolve("in/A_exemple.pdf"));

        WelinkCraFactureTarget t = m.map(m.read(sd), Inputs.of(Map.of(
            "numero_facture", "FAC-2026-006",
            "date_facture",   "30/11/2026",
            "bdc",            "BDC_WIT_2026_54",
            "taux",           "2500",
            "taux_tva",       "20"
        )));
        byte[] rendered = Renderer.renderDocx(committedTemplate, t);
        String bText   = flatten(bBytes);
        String renText = flatten(rendered);

        String[] expectedValues = {
            "FAC-2026-006",
            "30/11/2026",
            "29/01/2027",
            "Othmane Chahboune",
            "CGI Technologies et Solutions Maroc",
            "Java/Angular",
            "Novembre 2026",
            "BDC_WIT_2026_54",
            "17.0",
            "2,500.00",
            "42,500.00",
            "8,500.00",
            "51,000.00",
            "51 000,00",
            "cinquante et un mille dirhams"
        };
        for (String v : expectedValues) {
            assertThat(bText).as("sanity: B contains \"" + v + "\"").contains(v);
            assertThat(renText).as("rendered DOCX contains \"" + v + "\"").contains(v);
        }
    }

    // ── 3. User input overrides from-source + input defaults ─────────────────

    @Test
    void userEdit_overrides_values() throws Exception {
        WelinkCraFactureMapping m = new WelinkCraFactureMapping();
        SourceDocument sd = PdfReader.read(moduleRoot.resolve("in/A_exemple.pdf"));
        // User raises jours from 17 to 20 and changes BDC
        WelinkCraFactureTarget t = m.map(m.read(sd), Inputs.of(Map.of(
            "numero_facture", "FAC-2026-006",
            "date_facture",   "30/11/2026",
            "bdc",            "BDC_WIT_2026_55",
            "jours",          "20",
            "taux",           "2500",
            "taux_tva",       "20"
        )));
        assertThat(t.jours()).isEqualTo("20.0");
        assertThat(t.montant_ht()).isEqualTo("50,000.00 DH");
        assertThat(t.montant_tva()).isEqualTo("10,000.00 DH");
        assertThat(t.montant_ttc()).isEqualTo("60,000.00 DH");
        assertThat(t.bdc()).isEqualTo("BDC_WIT_2026_55");
    }

    /** Regression: the header "Total TTC à payer (DH) …" badge lives inside a
     *  DrawingML text box. Before Templater learned to walk into text boxes,
     *  that badge kept a literal "51,000.00 DH" and did NOT follow the TTC
     *  when the operator changed the jours/taux. Lock the dynamic behaviour in. */
    @Test
    void header_badge_TTC_follows_the_main_total() throws Exception {
        WelinkCraFactureMapping m = new WelinkCraFactureMapping();
        SourceDocument sd = PdfReader.read(moduleRoot.resolve("in/A_exemple.pdf"));
        WelinkCraFactureTarget t = m.map(m.read(sd), Inputs.of(Map.of(
            "numero_facture", "FAC-2026-006",
            "date_facture",   "30/11/2026",
            "bdc",            "BDC_WIT_2026_54",
            "jours",          "20",        // 20 × 2500 = 50 000 HT → 60 000 TTC
            "taux",           "2500",
            "taux_tva",       "20"
        )));
        byte[] rendered = Renderer.renderDocx(committedTemplate, t);
        // Grab every chunk of flat text, including DrawingML text boxes.
        String allText = flattenIncludingTextBoxes(rendered);
        assertThat(allText)
            .as("header badge must render the new TTC, not the stale one from B")
            .contains("60,000.00 DH")
            .doesNotContain("51,000.00 DH");
        // And the badge should appear at least twice — once in the main
        // table cell, at least once in the text-box callout.
        int occurrences = countOccurrences(allText, "60,000.00 DH");
        assertThat(occurrences)
            .as("the TTC amount must land in BOTH the table cell and the text-box callout")
            .isGreaterThanOrEqualTo(2);
    }

    // ── 4. Business rules ────────────────────────────────────────────────────

    @Test
    void checks_pass_for_the_committed_example() throws Exception {
        WelinkCraFactureMapping m = new WelinkCraFactureMapping();
        SourceDocument sd = PdfReader.read(moduleRoot.resolve("in/A_exemple.pdf"));
        WelinkCraFactureTarget t = m.map(m.read(sd), Inputs.of(Map.of(
            "numero_facture", "FAC-2026-006",
            "date_facture",   "30/11/2026",
            "bdc",            "BDC_WIT_2026_54",
            "taux",           "2500",
            "taux_tva",       "20"
        )));
        assertThat(m.checks(t)).allSatisfy(c -> assertThat(c.passed()).as(c.name()).isTrue());
    }

    @Test
    void checks_block_out_of_range_jours() throws Exception {
        WelinkCraFactureMapping m = new WelinkCraFactureMapping();
        SourceDocument sd = PdfReader.read(moduleRoot.resolve("in/A_exemple.pdf"));
        WelinkCraFactureTarget t = m.map(m.read(sd), Inputs.of(Map.of(
            "numero_facture", "FAC-2026-006",
            "date_facture",   "30/11/2026",
            "bdc",            "BDC_WIT_2026_54",
            "jours",          "42",
            "taux",           "2500",
            "taux_tva",       "20"
        )));
        assertThat(m.checks(t)).anyMatch(c -> !c.passed() && c.name().equals("Jours valides"));
    }

    @Test
    void checks_block_missing_bdc() throws Exception {
        WelinkCraFactureMapping m = new WelinkCraFactureMapping();
        SourceDocument sd = PdfReader.read(moduleRoot.resolve("in/A_exemple.pdf"));
        WelinkCraFactureTarget t = m.map(m.read(sd), Inputs.of(Map.of(
            "numero_facture", "FAC-2026-006",
            "date_facture",   "30/11/2026",
            "taux",           "2500",
            "taux_tva",       "20"
        )));
        assertThat(m.checks(t)).anyMatch(c -> !c.passed() && c.name().equals("BDC renseigné"));
    }

    // ── 5. Source reader extracts the expected values from the PV ───────────

    @Test
    void read_parses_the_committed_PV() throws Exception {
        WelinkCraFactureMapping m = new WelinkCraFactureMapping();
        SourceDocument sd = PdfReader.read(moduleRoot.resolve("in/A_exemple.pdf"));
        SourceDto s = m.read(sd);
        assertThat(s.consultant()).isEqualTo("Othmane Chahboune");
        assertThat(s.client_final()).isEqualTo("CGI Technologies et Solutions Maroc");
        assertThat(s.techno()).isEqualTo("Java/Angular");
        assertThat(s.periode()).isEqualTo("Novembre 2026");
        assertThat(s.jours()).isEqualTo(17);
    }

    // ── 6. Attach rendered PDF + page-1 PNG to the test report ───────────────

    @Test
    void pdf_page1_renderedToPng_attachedToReport() throws Exception {
        io.docflow.api.render.PdfConverter pdf = new io.docflow.api.render.PdfConverter();
        org.junit.jupiter.api.Assumptions.assumeTrue(pdf.isAvailable(),
            "LibreOffice not installed — PDF+PNG attachment skipped");

        WelinkCraFactureMapping m = new WelinkCraFactureMapping();
        SourceDocument sd = PdfReader.read(moduleRoot.resolve("in/A_exemple.pdf"));
        WelinkCraFactureTarget t = m.map(m.read(sd), Inputs.of(Map.of(
            "numero_facture", "FAC-2026-006",
            "date_facture",   "30/11/2026",
            "bdc",            "BDC_WIT_2026_54",
            "taux",           "2500",
            "taux_tva",       "20"
        )));
        byte[] rendered = Renderer.renderDocx(committedTemplate, t);
        byte[] pdfBytes = pdf.convert(rendered);
        assertThat(pdfBytes).isNotNull();

        Path reports = Path.of("target/reports");
        Files.createDirectories(reports);
        Files.write(reports.resolve("welink-cra-facture-page1.pdf"), pdfBytes);
        try (org.apache.pdfbox.pdmodel.PDDocument doc =
                org.apache.pdfbox.Loader.loadPDF(pdfBytes)) {
            var r = new org.apache.pdfbox.rendering.PDFRenderer(doc);
            javax.imageio.ImageIO.write(r.renderImageWithDPI(0, 150), "png",
                reports.resolve("welink-cra-facture-page1.png").toFile());
        }

        // Also render B to PNG for a side-by-side diff.
        byte[] bPdf = pdf.convert(bBytes);
        Files.write(reports.resolve("B-page1.pdf"), bPdf);
        try (org.apache.pdfbox.pdmodel.PDDocument doc =
                org.apache.pdfbox.Loader.loadPDF(bPdf)) {
            var r = new org.apache.pdfbox.rendering.PDFRenderer(doc);
            javax.imageio.ImageIO.write(r.renderImageWithDPI(0, 150), "png",
                reports.resolve("B-page1.png").toFile());
        }
        assertThat(reports.resolve("welink-cra-facture-page1.png")).exists();
        assertThat(reports.resolve("B-page1.png")).exists();
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static String flatten(byte[] docx) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (var doc = new org.apache.poi.xwpf.usermodel.XWPFDocument(new ByteArrayInputStream(docx))) {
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

    /** Like {@link #flatten}, but also walks into DrawingML text boxes
     *  (<w:drawing>/<w:pict> → <w:txbxContent> → <w:p>). */
    private static String flattenIncludingTextBoxes(byte[] docx) throws Exception {
        try (var doc = new org.apache.poi.xwpf.usermodel.XWPFDocument(new ByteArrayInputStream(docx))) {
            StringBuilder sb = new StringBuilder();
            org.apache.xmlbeans.XmlCursor c = doc.getDocument().getBody().newCursor();
            try {
                while (c.hasNextToken()) {
                    org.apache.xmlbeans.XmlCursor.TokenType tt = c.toNextToken();
                    if (tt == org.apache.xmlbeans.XmlCursor.TokenType.START) {
                        javax.xml.namespace.QName qn = c.getName();
                        if (qn != null
                            && "t".equals(qn.getLocalPart())
                            && "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                                .equals(qn.getNamespaceURI())) {
                            sb.append(c.getTextValue());
                        }
                    }
                }
            } finally {
                c.dispose();
            }
            return sb.toString();
        }
    }

    private static int countOccurrences(String haystack, String needle) {
        int n = 0, i = 0;
        while ((i = haystack.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }

    private static String pdfToText(Path pdf) throws Exception {
        try (var doc = org.apache.pdfbox.Loader.loadPDF(pdf.toFile())) {
            var s = new org.apache.pdfbox.text.PDFTextStripper();
            s.setSortByPosition(true);
            return s.getText(doc);
        }
    }
}
