package io.docflow.app.acceptance;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.app.gen.atelier.AtelierService;
import io.docflow.app.gen.atelier.DefineFieldRequest;
import io.docflow.app.gen.atelier.TestReport;
import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.signing.SigningService;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 1 BLOCKER — root cause isolation: a prior session's expected.json
 * (with a stale montant_ttc value) must NOT ship in the exported .dfpkg.
 *
 * <p>Before the fix: runTestFor PREFERS template-aligned values over
 * expected.json, so Tester happily returns 10/10 even with a bad JSON.
 * exportPackage then shipped the bad JSON; verifyExamples on import replayed
 * the engine, got the right numbers, and rejected the package with
 * "Paquet modifié ou corrompu".</p>
 */
@SpringBootTest
@WithMockUser
class StaleExpectedExportIT {

    @Autowired SigningService signingService;
    @Autowired PackageStore   packageStore;

    @Test
    void staleExpectedJson_exportStillImportsBecauseTemplateAlignmentWins(@TempDir Path ws) throws Exception {
        AtelierService svc = new AtelierService(ws, signingService);

        svc.updateLogicYaml("""
            version: "1"
            name: "Phase1 stale-expected"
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
              - name: montant_ttc
                type: amount
                source: formula
                formula: "round(jours * taux * (1 + taux_tva / 100), 2)"
            checks: []
            """);
        svc.updateCustomerYaml("""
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
            """);
        svc.loadDocumentA(buildDocx("Nombre de jours : 19", "Taux journalier : 3000"), "cra.docx");
        byte[] bFacture = buildDocx(
            "Montant TTC : 68 400,00"
        );
        svc.loadDocumentBExpected(bFacture, "facture.docx");

        // Click-define so the template gets {{montant_ttc}} + expected value is
        // captured. After this call expected.json has "68 400,00".
        svc.defineField(new DefineFieldRequest(
            "montant_ttc", "formula", "68 400,00", "amount",
            null, "round(jours * taux * (1 + taux_tva / 100), 2)", null, null));

        // Simulate a stale-state session: overwrite expected.json with wrong
        // numbers (what the live atelier had: {"client":"...", "montant_ttc":"400,00"}).
        // The template.docx + filled B.docx on disk are the ground truth.
        Path expectedJson = ws.resolve("examples").resolve("ex-01").resolve("expected.json");
        new ObjectMapper().writeValue(expectedJson.toFile(), Map.of(
            "client",      "Legacy Client",
            "montant_ttc", "400,00"                 // ← 400,00 (NOT 68 400,00) — stale value
        ));

        // Tester STILL passes 10/10 because it uses template alignment (expected_from B)
        List<TestReport> reports = svc.runAllTests();
        assertThat(reports.get(0).allPassed())
            .as("Tester reports pass — it uses template alignment, so stale JSON is invisible")
            .isTrue();

        // THE WHOLE POINT — exportPackage must also use template alignment so the
        // shipped package replays successfully. Before the fix: this blew up on
        // packageStore.importPackage with "obtenu=68400.00, attendu=400,00".
        byte[] pkg = svc.exportPackage();
        String pkgId = packageStore.importPackage(pkg);
        assertThat(pkgId).as("imported despite stale expected.json").isNotBlank();
    }

    private static byte[] buildDocx(String... lines) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
}
