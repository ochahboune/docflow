package io.docflow.app.acceptance;

import io.docflow.app.gen.atelier.AtelierException;
import io.docflow.app.gen.atelier.AtelierService;
import io.docflow.app.gen.atelier.FieldResult;
import io.docflow.app.gen.atelier.TestReport;
import io.docflow.app.gen.client.ClientRunResult;
import io.docflow.app.gen.client.ClientRunService;
import io.docflow.app.gen.client.RenderResult;
import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.pkg.DfpkgContents;
import io.docflow.core.gen.pkg.DfpkgWriter;
import io.docflow.core.gen.pkg.ExamplePair;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

/**
 * Phase 1 — CRA→Facture regression: 10-field logic, 6 sub-cases.
 *
 * Fields: 2 from_a, 3 input, 4 formula, 1 sequence.
 * Sub-cases a-b use AtelierService in a temp workspace (no Spring, no signing).
 * Sub-cases c-f use the Spring context (PackageStore, ClientRunService).
 */
@SpringBootTest
@WithMockUser
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CraRegressionIT {

    @Autowired PackageStore     packageStore;
    @Autowired SigningService   signingService;
    @Autowired ClientRunService clientRunService;

    // ── 10-field CRA: jours/taux (from_a) · taux_tva/numero_facture/date_facture (input)
    //                 · montant_ht/tva/ttc/montant_en_lettres (formula) · numero_sequence (sequence)

    private static final String LOGIC_10 = """
        version: "1"
        name: "CRA → Facture (régression)"
        fields:
          - name: jours
            type: number
            source: from_a
          - name: taux
            type: amount
            source: from_a
          - name: taux_tva
            type: number
            source: input
            default: "20"
          - name: numero_facture
            type: id
            source: input
          - name: date_facture
            type: text
            source: input
          - name: montant_ht
            type: amount
            source: formula
            formula: "jours * taux"
          - name: montant_tva
            type: amount
            source: formula
            formula: "round(montant_ht * taux_tva / 100, 2)"
          - name: montant_ttc
            type: amount
            source: formula
            formula: "montant_ht + montant_tva"
          - name: montant_en_lettres
            type: text
            source: formula
            formula: "words_fr(montant_ttc)"
          - name: numero_sequence
            type: id
            source: sequence
            format: "FAC-{yyyy}-{seq:4}"
        checks: []
        """;

    private static final String WRONG_FORMULA_LOGIC_10 =
        LOGIC_10.replace("jours * taux", "jours + taux");

    private static final String CUSTOMER_10 = """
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

    // ── a: AtelierService.runAllTests() → 10/10 matched with correct formula ──

    @Test
    @Order(1)
    void a_runAllTests_allTenFieldsMatch(@TempDir Path ws) throws Exception {
        AtelierService svc = new AtelierService(ws);
        svc.updateLogicYaml(LOGIC_10);
        svc.updateCustomerYaml(CUSTOMER_10);

        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        svc.loadDocumentA(docA, "cra.docx");

        // Expected values for formula fields only; from_a/input/sequence auto-pass when exp=null
        svc.setExpectedValue("montant_ht",          "57000.00");
        svc.setExpectedValue("montant_tva",         "11400.00");
        svc.setExpectedValue("montant_ttc",         "68400.00");
        svc.setExpectedValue("montant_en_lettres",  "soixante-huit mille quatre cents dirhams");

        List<TestReport> reports = svc.runAllTests();

        assertThat(reports).hasSize(1);
        TestReport r = reports.get(0);
        assertThat(r.allPassed()).as("allPassed").isTrue();

        List<FieldResult> fields = r.fields();
        assertThat(fields).as("field count").hasSize(10);
        assertThat(fields).allMatch(FieldResult::matched);
    }

    // ── b: Wrong formula → 4 fails → exportPackage throws AtelierException ────

    @Test
    @Order(2)
    void b_wrongFormula_fourFailsAndExportThrows(@TempDir Path ws) throws Exception {
        AtelierService svc = new AtelierService(ws);
        svc.updateLogicYaml(WRONG_FORMULA_LOGIC_10);
        svc.updateCustomerYaml(CUSTOMER_10);

        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        svc.loadDocumentA(docA, "cra.docx");

        // Set correct expected values — wrong formula produces different values → 4 mismatches
        svc.setExpectedValue("montant_ht",          "57000.00");
        svc.setExpectedValue("montant_tva",         "11400.00");
        svc.setExpectedValue("montant_ttc",         "68400.00");
        svc.setExpectedValue("montant_en_lettres",  "soixante-huit mille quatre cents dirhams");

        List<TestReport> reports = svc.runAllTests();

        assertThat(reports).hasSize(1);
        TestReport r = reports.get(0);
        assertThat(r.allPassed()).as("wrong formula → allPassed must be false").isFalse();

        List<String> failingFields = r.fields().stream()
            .filter(f -> !f.matched()).map(FieldResult::fieldName).toList();
        assertThat(failingFields)
            .as("exactly 4 formula fields fail")
            .containsExactlyInAnyOrder(
                "montant_ht", "montant_tva", "montant_ttc", "montant_en_lettres");

        assertThatThrownBy(svc::exportPackage)
            .isInstanceOf(AtelierException.class)
            .hasMessageContaining("Export impossible");
    }

    // ── c: renderAndAllocate twice → seq 1, 2; preview peeks seq 3 ───────────

    @Test
    @Order(3)
    void c_renderAndAllocate_sequenceIncrements() throws Exception {
        String pkgId = importMinimalPackage();

        Map<String, String> inputs = Map.of(
            "jours",          "19",
            "taux",           "3000.00",
            "taux_tva",       "20",
            "numero_facture", "FAC-TEST-001",
            "date_facture",   "2026-01-31"
        );

        RenderResult r1 = clientRunService.renderAndAllocate(pkgId, inputs);
        RenderResult r2 = clientRunService.renderAndAllocate(pkgId, inputs);

        assertThat(r1.sequence()).as("first sequence").isEqualTo(1);
        assertThat(r2.sequence()).as("second sequence").isEqualTo(2);
        assertThat(clientRunService.getHistory(pkgId)).as("history entries").hasSize(2);

        // Preview: peeked next = 3; numero_sequence formatted FAC-{year}-0003
        ClientRunResult preview = clientRunService.generate(pkgId, inputs);
        assertThat(preview.sequence()).as("preview peeks sequence 3").isEqualTo(3);
        int year = java.time.LocalDate.now().getYear();
        assertThat(preview.computedValues().get("numero_sequence"))
            .isEqualTo("FAC-" + year + "-0003");
    }

    // ── d: missing FROM_A field → French error with label, not field name ─────

    @Test
    @Order(4)
    void d_missingFromAField_returnsError() throws Exception {
        String pkgId = importMinimalPackage();

        // Key present (doc was dropped) but blank (field not found in doc)
        Map<String, String> inputs = Map.of("jours", "", "taux", "");

        ClientRunResult result = clientRunService.generate(pkgId, inputs);

        assertThat(result.allPassed()).isFalse();
        assertThat(result.errors()).isNotEmpty();
        String firstMsg = result.errors().get(0).get("message");
        assertThat(firstMsg)
            .as("error uses French label, not raw field name")
            .containsAnyOf("Nombre de jours", "Taux journalier")
            .contains("introuvable dans le document A");
    }

    // ── e: rendered DOCX has amounts, no {{ placeholders ─────────────────────

    @Test
    @Order(5)
    void e_renderedDocx_hasAmountsAndNoPlaceholders() throws Exception {
        byte[] templateDocx = buildDocx(
            "Montant HT : {{montant_ht}}",
            "Montant TVA : {{montant_tva}}",
            "Montant TTC : {{montant_ttc}}"
        );
        String pkgId = importPackageWithTemplate(templateDocx);

        Map<String, String> inputs = Map.of(
            "jours",          "19",
            "taux",           "3000.00",
            "taux_tva",       "20",
            "numero_facture", "FAC-TEST-001",
            "date_facture",   "2026-01-31"
        );

        RenderResult rr = clientRunService.renderAndAllocate(pkgId, inputs);

        assertThat(rr.docxBytes()).as("template rendered → docxBytes not null").isNotNull();

        // Extract text from the rendered DOCX
        StringBuilder text = new StringBuilder();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(rr.docxBytes()))) {
            for (XWPFParagraph p : doc.getParagraphs()) text.append(p.getText()).append('\n');
        }
        String rendered = text.toString();

        assertThat(rendered).as("no unresolved placeholders").doesNotContain("{{");
        assertThat(rendered).as("montant_ht rendered").contains("57");
        // Computed values map has the fr-MA formatted amounts
        assertThat(rr.computedValues().get("montant_ht")).isEqualTo("57 000,00");
    }

    // ── f: ClientRunResult.fieldLabels() uses French labels from customer.yaml ─

    @Test
    @Order(6)
    void f_fieldLabels_returnsFrenchLabels() throws Exception {
        String pkgId = importMinimalPackage();

        Map<String, String> inputs = Map.of(
            "jours",          "19",
            "taux",           "3000.00",
            "taux_tva",       "20",
            "numero_facture", "FAC-TEST-001",
            "date_facture",   "2026-01-31"
        );

        ClientRunResult result = clientRunService.generate(pkgId, inputs);

        assertThat(result.fieldLabels().get("jours"))
            .as("jours → customer.yaml label")
            .isEqualTo("Nombre de jours");
        assertThat(result.fieldLabels().get("taux"))
            .as("taux → customer.yaml label")
            .isEqualTo("Taux journalier");
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    // Unique per test-method instance: each @Test gets its own package name, so
    // counter.txt from previous runs never bleeds across test methods.
    private final String uniqueRunId = java.util.UUID.randomUUID().toString().substring(0, 8);

    private String importMinimalPackage() throws Exception {
        return importPackageWithTemplate(null);
    }

    private String importPackageWithTemplate(byte[] templateDocx) throws Exception {
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        Map<String, Object> expectedValues = Map.of(
            "montant_ht",          "57000.00",
            "montant_tva",         "11400.00",
            "montant_ttc",         "68400.00",
            "montant_en_lettres",  "soixante-huit mille quatre cents dirhams"
        );
        // Unique name per test-method run to avoid stale counter.txt on disk
        String pkgName = "CRA Régression " + uniqueRunId;
        String logic = LOGIC_10.replace("\"CRA → Facture (régression)\"", "\"" + pkgName + "\"");
        DfpkgContents contents = new DfpkgContents(
            logic, CUSTOMER_10, templateDocx,
            List.of(new ExamplePair("ex-01", docA, "docx", expectedValues)));
        byte[] pkg = DfpkgWriter.write(contents, pkgName, "1.0.0",
            signingService.privateKey(), signingService.publicKeyBase64());
        return packageStore.importPackage(pkg);
    }

    private byte[] buildDocx(String... lines) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
}
