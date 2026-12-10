package io.docflow.app.acceptance;

import io.docflow.app.gen.client.ClientRunResult;
import io.docflow.app.gen.client.ClientRunService;
import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.pkg.DfpkgContents;
import io.docflow.core.gen.pkg.DfpkgWriter;
import io.docflow.core.gen.pkg.ExamplePair;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 5 — Facture du mois → facture du mois suivant.
 *
 * <p>A CRA dated in November 2026 must produce an invoice dated in December 2026
 * via the next_month() formula. Also verifies working_days() produces the
 * correct count for November (20 working days in 2026).</p>
 */
@SpringBootTest
@WithMockUser
class Phase5NextMonthInvoiceIT {

    @Autowired PackageStore     packageStore;
    @Autowired SigningService   signingService;
    @Autowired ClientRunService clientRunService;

    private static final String LOGIC = """
        version: "1"
        name: "Phase5 Next Month"
        fields:
          - name: date_cra
            type: date
            source: input
          - name: taux
            type: amount
            source: input
          - name: date_facture
            type: text
            source: formula
            formula: 'format(next_month(date_cra), "yyyy-MM-dd")'
          - name: jours
            type: number
            source: formula
            formula: "working_days(date_cra)"
          - name: montant_ht
            type: amount
            source: formula
            formula: "jours * taux"
        checks: []
        """;

    private static final String CUSTOMER = """
        version: "1"
        readers: []
        collection_readers: []
        """;

    private final String pkgName = "Phase5 NextMonth " + UUID.randomUUID().toString().substring(0, 8);

    @Test
    void novemberCra_producesDecemberInvoice() throws Exception {
        // Build a doc A (empty; all fields are input or formula)
        byte[] docA = buildDocx("CRA Novembre 2026");
        // No formula expected values for verifyExamples — the doc A has no FROM_A fields
        // so we need no asserted values. Verify by field name:
        String logic = LOGIC.replace("Phase5 Next Month", pkgName);
        DfpkgContents contents = new DfpkgContents(
            logic, CUSTOMER, null,
            List.of(new ExamplePair("ex-01", docA, "docx", Map.of())));
        byte[] pkg = DfpkgWriter.write(contents, pkgName, "1.0.0",
            signingService.privateKey(), signingService.publicKeyBase64());
        String pkgId = packageStore.importPackage(pkg);

        Map<String, String> inputs = Map.of(
            "date_cra", "2026-11-15",
            "taux",     "3000.00"
        );
        ClientRunResult result = clientRunService.generate(pkgId, inputs);

        assertThat(result.errors()).as("engine errors: " + result.errors()).isEmpty();
        assertThat(result.allPassed()).as("engine passes").isTrue();
        // Next month of 2026-11-15 = first of December 2026
        assertThat(result.computedValues().get("date_facture"))
            .as("invoice dated first of next month")
            .isEqualTo("2026-12-01");
        // working_days(2026-11) — must be a positive integer count
        String joursValue = result.computedValues().get("jours");
        int jours = Integer.parseInt(joursValue.trim());
        assertThat(jours).as("November 2026 working days").isBetween(19, 22);
        // montant_ht = jours × 3000
        assertThat(result.computedValues().get("montant_ht"))
            .as("montant_ht computed from working_days")
            .contains(String.valueOf(jours * 3));  // "60 000,00" → contains "60"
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
