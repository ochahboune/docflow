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
 * Phase 5 — case 2: Facture → facture du mois suivant.
 *
 * <p>No code change — only configuration (logic.yaml using the existing
 * increment() and next_month() formula functions). Given a previous invoice's
 * number + date, the engine must produce the next month's invoice number
 * (sequence+1) and date (first of next month).</p>
 */
@SpringBootTest
@WithMockUser
class Phase5InvoiceChainIT {

    @Autowired PackageStore     packageStore;
    @Autowired SigningService   signingService;
    @Autowired ClientRunService clientRunService;

    // Config only: a "previous invoice → next invoice" transformation is expressible
    // purely as formula fields that chain from input date + id.
    private static final String LOGIC_CHAIN = """
        version: "1"
        name: "Phase5 invoice chain"
        fields:
          - name: numero_precedent
            type: id
            source: input
          - name: date_precedente
            type: date
            source: input
          - name: jours
            type: number
            source: input
          - name: taux
            type: amount
            source: input
          - name: numero_facture
            type: id
            source: formula
            formula: "increment(numero_precedent)"
          - name: date_facture
            type: text
            source: formula
            formula: 'format(next_month(date_precedente), "yyyy-MM-dd")'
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

    private final String pkgName = "Phase5 Chain " + UUID.randomUUID().toString().substring(0, 8);

    @Test
    void invoiceChain_octoberToNovember_configOnly() throws Exception {
        byte[] docA = buildDocx("Facture d'octobre — données saisies par l'utilisateur");
        // No formula expected values (sequence/chain is purely input-driven)
        String logic = LOGIC_CHAIN.replace("Phase5 invoice chain", pkgName);
        DfpkgContents contents = new DfpkgContents(
            logic, CUSTOMER, null,
            List.of(new ExamplePair("ex-01", docA, "docx", Map.of())));
        byte[] pkg = DfpkgWriter.write(contents, pkgName, "1.0.0",
            signingService.privateKey(), signingService.publicKeyBase64());
        String pkgId = packageStore.importPackage(pkg);

        // Previous invoice: FAC-2026-0003 dated 2026-10-15
        // Next invoice expected: FAC-2026-0004 dated 2026-11-01
        Map<String, String> inputs = Map.of(
            "numero_precedent", "FAC-2026-0003",
            "date_precedente", "2026-10-15",
            "jours",           "20",
            "taux",            "3000.00"
        );
        ClientRunResult result = clientRunService.generate(pkgId, inputs);

        assertThat(result.errors()).as("engine errors").isEmpty();
        assertThat(result.allPassed()).isTrue();
        assertThat(result.computedValues().get("numero_facture"))
            .as("sequence incremented").isEqualTo("FAC-2026-0004");
        assertThat(result.computedValues().get("date_facture"))
            .as("dated first of next month").isEqualTo("2026-11-01");
    }

    @Test
    void invoiceChain_novemberToDecember_wrapYear() throws Exception {
        byte[] docA = buildDocx("Facture — année bascule");
        String name = "Phase5 Chain Wrap " + UUID.randomUUID().toString().substring(0, 8);
        String logic = LOGIC_CHAIN.replace("Phase5 invoice chain", name);
        DfpkgContents contents = new DfpkgContents(
            logic, CUSTOMER, null,
            List.of(new ExamplePair("ex-01", docA, "docx", Map.of())));
        byte[] pkg = DfpkgWriter.write(contents, name, "1.0.0",
            signingService.privateKey(), signingService.publicKeyBase64());
        String pkgId = packageStore.importPackage(pkg);

        // Previous: FAC-2026-0099 on 2026-12-15
        // Next:     FAC-2026-0100 on 2027-01-01
        Map<String, String> inputs = Map.of(
            "numero_precedent", "FAC-2026-0099",
            "date_precedente", "2026-12-15",
            "jours",           "15",
            "taux",            "3000.00"
        );
        ClientRunResult result = clientRunService.generate(pkgId, inputs);

        assertThat(result.errors()).isEmpty();
        assertThat(result.computedValues().get("numero_facture")).isEqualTo("FAC-2026-0100");
        assertThat(result.computedValues().get("date_facture")).isEqualTo("2027-01-01");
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
