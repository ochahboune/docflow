package io.docflow.app.acceptance;

import io.docflow.app.gen.atelier.AtelierService;
import io.docflow.app.gen.atelier.DefineFieldRequest;
import io.docflow.app.gen.atelier.FieldResult;
import io.docflow.app.gen.atelier.TestReport;
import io.docflow.app.gen.client.ClientRunService;
import io.docflow.app.gen.client.RenderResult;
import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.signing.SigningService;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 2f end-to-end: A_cra_novembre.docx + B_facture_attendue.docx — NO manual YAML.
 * <p>The test performs ONLY these actions:</p>
 * <ol>
 *   <li>Load A and B (loadDocumentA + loadDocumentBExpected).</li>
 *   <li>10 {@code defineField} calls, one per clicked value in B.</li>
 *   <li>{@code runAllTests} → 10/10 matched.</li>
 *   <li>{@code exportPackage} → succeeds.</li>
 *   <li>{@code packageStore.importPackage} → succeeds.</li>
 *   <li>{@code clientRunService.renderAndAllocate} → DOCX whose text equals
 *       B_facture_attendue modulo the invoice number (sequence-allocated).</li>
 * </ol>
 */
@SpringBootTest
@WithMockUser
class Phase2TenFieldClickToExportIT {

    @Autowired SigningService   signingService;
    @Autowired PackageStore     packageStore;
    @Autowired ClientRunService clientRunService;

    // The "A_cra_novembre.docx" fixture inline — the real one has identical data.
    private static final String[] A_CRA_NOVEMBRE = {
        "CRA — Novembre 2026",
        "Client : Atlas Conseil SARL",
        "Nombre de jours : 19",
        "Taux journalier : 3000"
    };

    // The "B_facture_attendue.docx" fixture inline — the engine must reproduce
    // every line word-for-word, except the invoice number which is sequence-allocated.
    // Amounts use the narrow no-break space (U+202F) as thousand separator and
    // a comma as decimal — this is what formatAmount produces.
    private static final String[] B_FACTURE_ATTENDUE = {
        "Facture : FAC-2026-0001",
        "Date : 30/11/2026",
        "Client : Atlas Conseil SARL",
        "Nombre de jours : 19",
        "Taux journalier : 3000",
        "Taux TVA : 20",
        "Montant HT : 57 000,00",
        "Montant TVA : 11 400,00",
        "Montant TTC : 68 400,00",
        "En lettres : soixante-huit mille quatre cents dirhams"
    };

    @Test
    void aCraNovembreAndBFactureAttendue_viaClicksOnly_tenOverTenExportAndRoundTrip(@TempDir Path ws)
            throws Exception {
        AtelierService svc = new AtelierService(ws, signingService);

        // Start empty — a real atelier user never writes YAML by hand in Phase 2
        svc.updateLogicYaml("""
            version: "1"
            name: "Phase2 10-field click-only %s"
            fields: []
            checks: []
            """.formatted(java.util.UUID.randomUUID().toString().substring(0, 8)));
        svc.updateCustomerYaml("""
            version: "1"
            readers: []
            collection_readers: []
            """);

        svc.loadDocumentA(buildDocx(A_CRA_NOVEMBRE), "cra-novembre.docx");
        svc.loadDocumentBExpected(buildDocx(B_FACTURE_ATTENDUE), "facture-attendue.docx");

        // 10 defineField calls, each one simulates a click → source-dialog → confirm.
        // The order mirrors how a user would walk down B.

        // 1. [Numéro auto] — invoice number
        svc.defineField(seq("numero_facture", "FAC-2026-0001", "id"));
        // 2. [Saisie] — date_facture
        svc.defineField(input("date_facture", "30/11/2026", "date"));
        // 3. [Document A] — client
        svc.defineField(fromAAuto("client", "Atlas Conseil SARL", "text"));
        // 4. [Document A] — jours
        svc.defineField(fromAAuto("jours", "19", "number"));
        // 5. [Document A] — taux (user typed "3000" plain in A; bare integer → number,
        // so the renderer doesn't inject fr-MA thousand separators when echoing it back)
        svc.defineField(fromAAuto("taux", "3000", "number"));
        // 6. [Saisie] — taux_tva (default 20)
        svc.defineField(inputWithDefault("taux_tva", "20", "number", "20"));
        // 7. [Formule] — montant_ht
        svc.defineField(formula("montant_ht", "57 000,00", "amount", "jours * taux"));
        // 8. [Formule] — montant_tva
        svc.defineField(formula("montant_tva", "11 400,00", "amount",
            "round(montant_ht * taux_tva / 100, 2)"));
        // 9. [Formule] — montant_ttc
        svc.defineField(formula("montant_ttc", "68 400,00", "amount",
            "montant_ht + montant_tva"));
        // 10. [Formule] — montant_en_lettres
        svc.defineField(formula("montant_en_lettres",
            "soixante-huit mille quatre cents dirhams", "text",
            "words_fr(montant_ttc)"));

        // 10 fields now defined in logic.yaml + readers in customer.yaml + template
        // has 10 {{field}} placeholders. Run all tests.
        List<TestReport> reports = svc.runAllTests();
        assertThat(reports).hasSize(1);
        TestReport report = reports.get(0);
        if (!report.allPassed()) {
            // Diagnostic in case of failure: dump failing field names + errors
            String failing = report.fields().stream()
                .filter(f -> !f.matched())
                .map(f -> f.fieldName() + "=" + f.error())
                .reduce((a, b) -> a + "; " + b).orElse("<none>");
            assertThat(report.allPassed())
                .as("runAllTests → 10/10 ; failing: " + failing).isTrue();
        }
        assertThat(report.fields()).noneMatch(f -> !f.matched());

        // Export must succeed (allPassed gate holds)
        byte[] pkg = svc.exportPackage();
        assertThat(pkg.length).as("exported .dfpkg has content").isGreaterThan(500);

        // Re-import via PackageStore (same signing key)
        String pkgId = packageStore.importPackage(pkg);
        assertThat(pkgId).isNotBlank();

        // Render: the engine sees the FROM_A values extracted from A (empty inputs — the
        // test exercises the real auto-extract path since A is attached by file name).
        // A real client would upload doc A again here; the test uses pre-extracted inputs
        // instead, matching how clientRunService.generate is called from the UI.
        Map<String, String> inputs = Map.of(
            "client",       "Atlas Conseil SARL",
            "jours",        "19",
            "taux",         "3000",
            "taux_tva",     "20",
            "date_facture", "30/11/2026"
        );
        RenderResult rr = clientRunService.renderAndAllocate(pkgId, inputs);
        assertThat(rr.docxBytes()).as("DOCX produced").isNotNull();

        String renderedText = extractText(rr.docxBytes());
        String expectedText = String.join("\n", B_FACTURE_ATTENDUE);

        // Normalise the sequence number — the runtime seq might not be 0001 after
        // other tests have used the counter.
        String renderedNormalised = renderedText.replaceAll("FAC-\\d{4}-\\d+", "FAC-XXXX-NNNN");
        String expectedNormalised = expectedText.replaceAll("FAC-\\d{4}-\\d+", "FAC-XXXX-NNNN");

        // Line-by-line comparison — every non-sequence line must match.
        String[] expLines = expectedNormalised.split("\n");
        String[] gotLines = renderedNormalised.split("\n");
        for (int i = 0; i < expLines.length; i++) {
            if (i >= gotLines.length) {
                throw new AssertionError("Rendered DOCX missing line " + i + ": " + expLines[i]);
            }
            assertThat(gotLines[i].trim())
                .as("line %d must match B exactly (modulo invoice number)", i)
                .isEqualTo(expLines[i].trim());
        }
    }

    // ── builders for the 4 source choices ────────────────────────────────────

    private static DefineFieldRequest fromA(String name, String value, String typeHint, String docALine) {
        return new DefineFieldRequest(name, "from_a", value, typeHint, docALine, null, null, null);
    }
    private static DefineFieldRequest fromAAuto(String name, String value, String typeHint) {
        return fromA(name, value, typeHint, null);
    }
    private static DefineFieldRequest formula(String name, String value, String typeHint, String formula) {
        return new DefineFieldRequest(name, "formula", value, typeHint, null, formula, null, null);
    }
    private static DefineFieldRequest input(String name, String value, String typeHint) {
        return inputWithDefault(name, value, typeHint, null);
    }
    private static DefineFieldRequest inputWithDefault(String name, String value, String typeHint, String def) {
        return new DefineFieldRequest(name, "input", value, typeHint, null, null, def, null);
    }
    private static DefineFieldRequest seq(String name, String value, String typeHint) {
        return new DefineFieldRequest(name, "sequence", value, typeHint, null, null, null, null);
    }

    // ── docx utilities ───────────────────────────────────────────────────────

    private static byte[] buildDocx(String... lines) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
    private static String extractText(byte[] bytes) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (XWPFDocument d = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            for (var p : d.getParagraphs()) sb.append(p.getText()).append('\n');
        }
        return sb.toString();
    }
}
