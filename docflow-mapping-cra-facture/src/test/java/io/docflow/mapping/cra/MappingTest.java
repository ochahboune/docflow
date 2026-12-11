package io.docflow.mapping.cra;

import io.docflow.api.Inputs;
import io.docflow.api.doc.DocumentImpl;
import io.docflow.api.doc.SourceDocument;
import io.docflow.api.read.DocxReader;
import io.docflow.api.render.Renderer;
import org.junit.jupiter.api.*;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MappingTest for CRA → Facture.
 *
 * <p>Fixtures:</p>
 * <ul>
 *   <li>{@code src/test/resources/fixtures/B_facture_attendue.docx} is the
 *       committed static oracle — the "real" invoice with styled runs.</li>
 *   <li>{@code src/main/resources/templates/facture.docx} is the poi-tl
 *       template, which MUST be byte-identical to {@code templatifyB(B)}.
 *       If it ever drifts, re-run {@link FixtureBuilder#main}.</li>
 * </ul>
 */
class MappingTest {

    static byte[] bBytes;
    static byte[] committedTemplate;

    @BeforeAll
    static void loadFixtures() throws Exception {
        try (InputStream in = MappingTest.class.getResourceAsStream("/fixtures/B_facture_attendue.docx")) {
            assertThat(in).as("B fixture must be on test classpath").isNotNull();
            bBytes = in.readAllBytes();
        }
        try (InputStream in = MappingTest.class.getResourceAsStream("/templates/facture.docx")) {
            assertThat(in).as("committed template must be on main classpath").isNotNull();
            committedTemplate = in.readAllBytes();
        }
    }

    // ── template has exactly the placeholders the DTO advertises ──────────

    @Test
    void committed_template_placeholders_match_target_fields() throws Exception {
        String text = flatten(committedTemplate);
        java.util.Set<String> placeholders = new java.util.TreeSet<>();
        var m = java.util.regex.Pattern.compile("\\{\\{([a-zA-Z_][a-zA-Z_0-9]*)\\}\\}").matcher(text);
        while (m.find()) placeholders.add(m.group(1));
        // Expect exactly the CraFactureTarget field names the template writes into.
        assertThat(placeholders).containsExactlyInAnyOrder(
            "numero_facture", "client", "mois", "jours", "taux", "taux_tva",
            "montant_ht", "montant_tva", "montant_ttc", "montant_en_lettres"
        );
    }

    // ── 10/10 per-field reproduction of B (the "Welink invoice" test) ──────

    @Test
    void rendering_withBsOwnInputs_reproducesEveryOriginalValue() throws Exception {
        CraFactureMapping m = new CraFactureMapping();
        Path tmp = Files.createTempDirectory("cra-");
        Path aPath = tmp.resolve("A.docx");
        Files.write(aPath, FixtureBuilder.craA());
        SourceDocument sd = DocxReader.read(aPath, Locale.forLanguageTag("fr-MA"));
        CraFactureTarget t = m.map(m.read(sd),
            Inputs.of(Map.of("numero_facture", "FAC-2026-0001")));
        byte[] rendered = Renderer.renderDocx(committedTemplate, t);
        String bText   = flatten(bBytes);
        String renText = flatten(rendered);

        // Every value the operator typed into B must appear verbatim in the rendered DOCX.
        String[] expectedValues = {
            "FAC-2026-0001",
            "Atlas Conseil SARL",
            "Novembre 2026",
            "19",
            "3 000,00",
            "20",
            "57 000,00",
            "11 400,00",
            "68 400,00",
            "soixante-huit mille quatre cents dirhams"
        };
        int matched = 0;
        for (String v : expectedValues) {
            boolean inB   = bText.replace(' ', ' ').replace(' ', ' ').contains(v);
            boolean inRen = renText.replace(' ', ' ').replace(' ', ' ').contains(v);
            assertThat(inB).as("sanity: B contains " + v).isTrue();
            assertThat(inRen).as("rendered DOCX contains " + v).isTrue();
            matched++;
        }
        assertThat(matched)
            .as("10/10 B values reproduced by the generated CraFactureTarget")
            .isEqualTo(expectedValues.length);
    }

    // ── build check: every tag the template uses must be a field on the target ─

    @Test
    void every_template_tag_is_a_field_on_the_generated_target() throws Exception {
        String text = flatten(committedTemplate);
        java.util.Set<String> placeholders = new java.util.TreeSet<>();
        var m = java.util.regex.Pattern.compile("\\{\\{([a-zA-Z_][a-zA-Z_0-9]*)\\}\\}").matcher(text);
        while (m.find()) placeholders.add(m.group(1));

        java.util.Set<String> recordFields = new java.util.TreeSet<>();
        for (var rc : CraFactureTarget.class.getRecordComponents()) recordFields.add(rc.getName());

        assertThat(placeholders)
            .as("every {{tag}} in the template must have a field on CraFactureTarget — "
              + "if this fails, rerun `mvn docflow-codegen:generate`")
            .isSubsetOf(recordFields);
    }

    @Test
    void generated_DOCX_text_equals_B_lineByLine_exceptSequenceNumber() throws Exception {
        CraFactureMapping m = new CraFactureMapping();
        Path tmp = Files.createTempDirectory("cra-");
        Path aPath = tmp.resolve("A.docx");
        Files.write(aPath, FixtureBuilder.craA());

        SourceDocument sd = DocxReader.read(aPath, Locale.forLanguageTag("fr-MA"));
        CraFactureTarget t = m.map(m.read(sd), Inputs.of(Map.of("numero_facture", "FAC-2026-0001")));
        byte[] rendered = Renderer.renderDocx(committedTemplate, t);

        String bText   = flatten(bBytes);
        String renText = flatten(rendered);
        String bNorm   = bText.replaceAll("FAC-\\d{4}-\\d+", "FAC-XXXX-NNNN");
        String renNorm = renText.replaceAll("FAC-\\d{4}-\\d+", "FAC-XXXX-NNNN");
        assertThat(renNorm)
            .as("generated DOCX text == committed B text (modulo invoice number)")
            .isEqualTo(bNorm);
    }

    // ── FromSource is editable: user input overrides A ────────────────────

    @Test
    void userEdit_overrides_FromSource_values() {
        CraFactureMapping m = new CraFactureMapping();
        SourceDto s = new SourceDto("Atlas Conseil SARL", "Novembre 2026", 19, new BigDecimal("3000"));
        // User raises jours from 19 to 21
        CraFactureTarget t = m.map(s, Inputs.of(Map.of("jours", "21")));
        assertThat(t.jours()).isEqualTo(21);
        assertThat(t.montant_ht()).isEqualByComparingTo("63000.00");
        assertThat(t.montant_tva()).isEqualByComparingTo("12600.00");
        assertThat(t.montant_ttc()).isEqualByComparingTo("75600.00");
    }

    // ── Per-field errors: missing value empties its OWN field only ────────

    @Test
    void missing_Nombre_de_jours_fillsOtherFieldsButFlagsJoursOnly() throws Exception {
        CraFactureMapping m = new CraFactureMapping();
        SourceDocument sd = DocxReader.read(FixtureBuilder.craA_withoutJours(),
            Locale.forLanguageTag("fr-MA"));
        // read() does NOT throw — it returns a tolerant SourceDto
        SourceDto s = m.read(sd);
        assertThat(s.client()).isEqualTo("Atlas Conseil SARL");
        assertThat(s.mois()).isEqualTo("Novembre 2026");
        assertThat(s.jours()).isEqualTo(0);
        assertThat(s.taux()).isEqualByComparingTo("3000");

        // fieldErrors() reports only the jours gap
        Map<String, String> errs = m.fieldErrors(sd);
        assertThat(errs).containsOnlyKeys("jours");
        assertThat(errs.get("jours")).isEqualTo("Nombre de jours : introuvable dans le document A");
    }

    @Test
    void checks_blocksOutOfRangeJours() {
        CraFactureMapping m = new CraFactureMapping();
        CraFactureTarget t = m.map(
            new SourceDto("Atlas", "Nov", 42, new BigDecimal("3000")),
            Inputs.of(Map.of("taux_tva", "20")));
        assertThat(m.checks(t)).anyMatch(c -> !c.passed() && c.name().equals("Jours valides"));
    }

    @Test
    void checks_passForValidInvoice() {
        CraFactureMapping m = new CraFactureMapping();
        CraFactureTarget t = m.map(
            new SourceDto("Atlas Conseil SARL", "Nov 2026", 19, new BigDecimal("3000")),
            Inputs.of(Map.of("taux_tva", "20")));
        assertThat(m.checks(t)).allSatisfy(c -> assertThat(c.passed()).as(c.name()).isTrue());
    }

    @Test
    void pdf_page1_renderedToPng_attachedToReport() throws Exception {
        io.docflow.api.render.PdfConverter pdf = new io.docflow.api.render.PdfConverter();
        org.junit.jupiter.api.Assumptions.assumeTrue(pdf.isAvailable(),
            "LibreOffice not installed — PDF+PNG attachment skipped");

        CraFactureMapping m = new CraFactureMapping();
        SourceDocument sd = new DocumentImpl(java.util.List.of(
            "Client : Atlas Conseil SARL",
            "Mois : Novembre 2026",
            "Nombre de jours : 19",
            "Taux journalier : 3000"
        ), java.util.List.of(), Locale.forLanguageTag("fr-MA"));
        CraFactureTarget t = m.map(m.read(sd), Inputs.of(Map.of("numero_facture", "FAC-2026-0001")));
        byte[] rendered = Renderer.renderDocx(committedTemplate, t);
        byte[] pdfBytes = pdf.convert(rendered);
        assertThat(pdfBytes).isNotNull();

        Path reports = Path.of("target/reports");
        Files.createDirectories(reports);
        Files.write(reports.resolve("facture-page1.pdf"), pdfBytes);
        try (org.apache.pdfbox.pdmodel.PDDocument doc =
                org.apache.pdfbox.Loader.loadPDF(pdfBytes)) {
            var r = new org.apache.pdfbox.rendering.PDFRenderer(doc);
            javax.imageio.ImageIO.write(r.renderImageWithDPI(0, 150), "png",
                reports.resolve("facture-page1.png").toFile());
        }
        assertThat(reports.resolve("facture-page1.png")).exists();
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
}
