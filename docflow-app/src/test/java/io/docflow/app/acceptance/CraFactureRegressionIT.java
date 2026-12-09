package io.docflow.app.acceptance;

import io.docflow.app.gen.client.ClientRunResult;
import io.docflow.app.gen.client.ClientRunService;
import io.docflow.app.gen.client.RenderResult;
import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.pkg.DfpkgContents;
import io.docflow.core.gen.pkg.DfpkgReader;
import io.docflow.core.gen.pkg.DfpkgWriter;
import io.docflow.core.gen.pkg.ExamplePair;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Phase 1 regression suite: CRA -> Facture mensuelle
 * Tests are ordered and share a single package import (via @BeforeAll).
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CraFactureRegressionIT {

    @TempDir
    static Path sharedTempDir;

    SigningService   signingService;
    PackageStore     packageStore;
    ClientRunService clientRunService;
    String           pkgId;
    int              year = LocalDate.now().getYear();

    // ---- Fixtures -----------------------------------------------------------

    static final String CRA_LOGIC = """
        version: "1"
        name: "CRA -> Facture mensuelle"
        fields:
          - name: client
            type: text
            source: input
            label: "Client"
          - name: mois
            type: text
            source: input
            label: "Mois"
          - name: jours
            type: number
            source: from_a
            label: "Nombre de jours"
          - name: taux
            type: amount
            source: from_a
            label: "Taux journalier"
          - name: taux_tva
            type: number
            source: input
            default: "20"
            label: "Taux de TVA"
          - name: numero
            type: id
            source: sequence
            format: "FAC-{yyyy}-{seq:4}"
            label: "Numero facture"
          - name: montant_ht
            type: amount
            source: formula
            formula: "jours * taux"
            label: "Montant HT"
          - name: montant_tva
            type: amount
            source: formula
            formula: "round(montant_ht * taux_tva / 100, 2)"
            label: "TVA"
          - name: montant_ttc
            type: amount
            source: formula
            formula: "montant_ht + montant_tva"
            label: "Montant TTC"
          - name: montant_en_lettres
            type: text
            source: formula
            formula: "words_fr(montant_ttc)"
            label: "Montant en lettres"
        checks: []
        """;

    static final String CRA_CUSTOMER = """
        version: "1"
        readers:
          - field: jours
            label: "Nombre de jours"
            where: same_line
            type: number
          - field: taux
            label: "Taux journalier"
            where: same_line
            type: amount
        collection_readers: []
        """;

    static final Map<String, Object> EXPORT_EXPECTED = Map.of(
        "montant_ht",         "57000.00",
        "montant_tva",        "11400.00",
        "montant_ttc",        "68400.00",
        "montant_en_lettres", "soixante-huit mille quatre cents dirhams"
    );

    static final Map<String, String> FULL_INPUTS = Map.of(
        "client",   "Atlas Conseil SARL",
        "mois",     "Novembre 2026",
        "jours",    "19",
        "taux",     "3000.00",
        "taux_tva", "20"
    );

    // Narrow no-break space separator used by formatAmount (U+202F)
    static final String NBSP = " ";

    // ---- Setup --------------------------------------------------------------

    @BeforeAll
    void setUpAll() throws Exception {
        signingService   = new SigningService(sharedTempDir.toString());
        packageStore     = new PackageStore(sharedTempDir.toString(), signingService);
        clientRunService = new ClientRunService(sharedTempDir.toString(), packageStore);

        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        byte[] templateDocx = buildDocx(
            "Client : {{client}}",
            "Mois : {{mois}}",
            "Numero : {{numero}}",
            "Montant HT : {{montant_ht}}",
            "TVA : {{montant_tva}}",
            "Montant TTC : {{montant_ttc}}",
            "En lettres : {{montant_en_lettres}}"
        );
        DfpkgContents contents = new DfpkgContents(
            CRA_LOGIC, CRA_CUSTOMER, templateDocx,
            List.of(new ExamplePair("ex-01", docA, "docx", EXPORT_EXPECTED)));
        byte[] pkg = DfpkgWriter.write(contents, "CRA Facture mensuelle", "1.0.0",
            signingService.privateKey(), signingService.publicKeyBase64());
        pkgId = packageStore.importPackage(pkg);
    }

    // ---- 1a. Correct config -> 10/10 fields, export allowed -----------------

    @Test @Order(1)
    void cra_correctConfig_allTenFieldsMatchExpected_exportAllowed() throws Exception {
        // Export allowed: verifyExamples must return no failures
        List<String> failures = DfpkgReader.verifyExamples(packageStore.loadPackage(pkgId));
        assertThat(failures).as("verifyExamples: no failures expected").isEmpty();

        // All 10 fields must appear in generate() computedValues
        ClientRunResult result = clientRunService.generate(pkgId, FULL_INPUTS);
        assertThat(result.allPassed()).as("allPassed").isTrue();

        Map<String, String> cv = result.computedValues();
        assertThat(cv.get("client")).isEqualTo("Atlas Conseil SARL");
        assertThat(cv.get("mois")).isEqualTo("Novembre 2026");
        assertThat(cv.get("jours")).isEqualTo("19");
        assertThat(cv.get("taux")).isEqualTo("3" + NBSP + "000,00");
        assertThat(cv.get("taux_tva")).isEqualTo("20");
        assertThat(cv.get("numero")).matches("FAC-\\d{4}-\\d{4}");
        assertThat(cv.get("montant_ht")).isEqualTo("57" + NBSP + "000,00");
        assertThat(cv.get("montant_tva")).isEqualTo("11" + NBSP + "400,00");
        assertThat(cv.get("montant_ttc")).isEqualTo("68" + NBSP + "400,00");
        assertThat(cv.get("montant_en_lettres"))
            .isEqualTo("soixante-huit mille quatre cents dirhams");
    }

    // ---- 1b. Wrong formula -> 4 fields fail, export refused -----------------

    @Test @Order(2)
    void cra_wrongMontantHtFormula_specificFieldsFail_exportRefused() throws Exception {
        String wrongLogic = CRA_LOGIC.replace(
            "formula: \"jours * taux\"",
            "formula: \"jours + taux\"");
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        DfpkgContents wrongContents = new DfpkgContents(
            wrongLogic, CRA_CUSTOMER, null,
            List.of(new ExamplePair("ex-01", docA, "docx", EXPORT_EXPECTED)));

        List<String> failures = DfpkgReader.verifyExamples(wrongContents);

        assertThat(failures).as("4 formula fields must fail").hasSize(4);
        assertThat(failures.stream().anyMatch(f -> f.contains("montant_ht"))).isTrue();
        assertThat(failures.stream().anyMatch(f -> f.contains("montant_tva"))).isTrue();
        assertThat(failures.stream().anyMatch(f -> f.contains("montant_ttc"))).isTrue();
        assertThat(failures.stream().anyMatch(f -> f.contains("montant_en_lettres"))).isTrue();
    }

    // ---- 1c. Two downloads -> seq 1/2, 2 history rows, preview shows 0003 ---

    @Test @Order(3)
    void cra_twoDownloads_sequenceIds_historyRows_previewProvisoire() throws Exception {
        RenderResult r1 = clientRunService.renderAndAllocate(pkgId, FULL_INPUTS);
        RenderResult r2 = clientRunService.renderAndAllocate(pkgId, FULL_INPUTS);

        assertThat(r1.sequence()).isEqualTo(1);
        assertThat(r2.sequence()).isEqualTo(2);
        assertThat(r1.docxBytes()).as("first render: DOCX produced").isNotNull();
        assertThat(r2.docxBytes()).as("second render: DOCX produced").isNotNull();

        assertThat(clientRunService.getHistory(pkgId)).hasSize(2);

        assertThat(r1.computedValues().get("numero")).isEqualTo("FAC-" + year + "-0001");
        assertThat(r2.computedValues().get("numero")).isEqualTo("FAC-" + year + "-0002");

        // generate() shows next provisional number
        ClientRunResult preview = clientRunService.generate(pkgId, FULL_INPUTS);
        assertThat(preview.previewFields()).contains("numero");
        assertThat(preview.computedValues().get("numero")).isEqualTo("FAC-" + year + "-0003");
    }

    // ---- 1d. CRA sans jours -> introuvable error, downloads blocked ---------

    @Test @Order(4)
    void cra_sansJoursDoc_introuvableError_downloadsBlocked() throws Exception {
        byte[] docSansJours = buildDocx("Taux journalier : 3000");

        Map<String, String> extracted = clientRunService.extract(pkgId, docSansJours, "docx");
        assertThat(extracted).containsKey("jours");
        assertThat(extracted.get("jours")).as("jours absent from doc -> blank").isBlank();

        ClientRunResult result = clientRunService.generate(pkgId, extracted);
        assertThat(result.allPassed()).as("allPassed must be false").isFalse();
        assertThat(result.docxReady()).as("docxReady must be false").isFalse();
        assertThat(result.errors()).hasSize(1);
        String msg = result.errors().get(0).getOrDefault("message", "");
        assertThat(msg).contains("Nombre de jours").contains("introuvable dans le document A");
    }

    // ---- 1e. Generated DOCX: no {{...}}, amounts in fr-MA format ------------

    @Test @Order(5)
    void cra_renderedDocx_noPlaceholders_formattedAmounts() throws Exception {
        RenderResult rr = clientRunService.renderAndAllocate(pkgId, FULL_INPUTS);
        assertThat(rr.docxBytes()).as("template -> DOCX bytes not null").isNotNull();

        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(rr.docxBytes()))) {
            String allText = doc.getParagraphs().stream()
                .map(XWPFParagraph::getText)
                .reduce("", (a, b) -> a + "\n" + b);

            assertThat(allText).as("no unresolved {{...}} in rendered DOCX").doesNotContain("{{");
            assertThat(allText).as("montant_ht formatted fr-MA")
                .contains("57" + NBSP + "000,00");
            assertThat(allText).as("montant_ttc formatted fr-MA")
                .contains("68" + NBSP + "400,00");
        }
    }

    // ---- 1f. Generated PDF: contains FAC- ref and TTC amount ----------------

    @Test @Order(6)
    void cra_renderedPdf_containsFacAndAmount() throws Exception {
        int seq = clientRunService.latestSequence(pkgId);
        assumeTrue(seq > 0, "need a rendered sequence; skip if none");

        byte[] pdf = clientRunService.downloadPdf(pkgId, seq);
        assumeTrue(pdf != null, "LibreOffice required for PDF conversion; skipping");

        try (PDDocument pdfDoc = Loader.loadPDF(pdf)) {
            String text = new PDFTextStripper().getText(pdfDoc);
            // Normalize NBSP variants so we can check the number
            String normalized = text.replace(' ', ' ').replace(' ', ' ');
            assertThat(text).as("PDF contains FAC invoice number").contains("FAC-");
            assertThat(normalized).as("PDF contains TTC amount").contains("68 400,00");
        }
    }

    // ---- Labels: generate() exposes French labels, not technical names ------

    @Test @Order(7)
    void cra_fieldLabels_labelsNotTechnicalNames() throws Exception {
        ClientRunResult result = clientRunService.generate(pkgId, FULL_INPUTS);

        Map<String, String> labels = result.fieldLabels();

        assertThat(labels.get("client")).isEqualTo("Client");
        assertThat(labels.get("mois")).isEqualTo("Mois");
        assertThat(labels.get("jours")).isEqualTo("Nombre de jours");
        assertThat(labels.get("taux")).isEqualTo("Taux journalier");
        assertThat(labels.get("taux_tva")).isEqualTo("Taux de TVA");
        assertThat(labels.get("numero")).isEqualTo("Numero facture");
        assertThat(labels.get("montant_ht")).isEqualTo("Montant HT");
        assertThat(labels.get("montant_tva")).isEqualTo("TVA");
        assertThat(labels.get("montant_ttc")).isEqualTo("Montant TTC");
        assertThat(labels.get("montant_en_lettres")).isEqualTo("Montant en lettres");

        // Technical names must not appear as label values
        assertThat(labels.values())
            .doesNotContain("taux_tva", "montant_ht", "montant_en_lettres", "jours", "numero");
    }

    // ---- Helper -------------------------------------------------------------

    private byte[] buildDocx(String... lines) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
}
