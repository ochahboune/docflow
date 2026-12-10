package io.docflow.app.acceptance;

import io.docflow.app.gen.atelier.AtelierService;
import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.signing.SigningService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;

import java.io.ByteArrayOutputStream;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BLOCKER regression: a freshly exported .dfpkg must import back into the same
 * server (same signing key). Exercises both DOCX-A and PDF-A paths.
 */
@SpringBootTest
@WithMockUser
class BlockerExportImportIT {

    @Autowired SigningService signingService;
    @Autowired PackageStore   packageStore;

    private static final String LOGIC_WITH_SEQUENCE = """
        version: "1"
        name: "Blocker CRA 10-field"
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
          - name: date_facture
            type: text
            source: input
            default: "2026-01-31"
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
          - name: numero_sequence
            type: id
            source: sequence
            format: "FAC-{yyyy}-{seq:4}"
        checks: []
        """;

    private static final String CUSTOMER = """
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

    @Test
    void docxA_exportThenImport_sameServer(@TempDir Path ws) throws Exception {
        AtelierService svc = new AtelierService(ws, signingService);

        String logic = LOGIC_WITH_SEQUENCE.replace(
            "\"Blocker CRA 10-field\"", "\"Blocker DOCX " + java.util.UUID.randomUUID() + "\"");
        svc.updateLogicYaml(logic);
        svc.updateCustomerYaml(CUSTOMER);
        svc.loadDocumentA(buildDocx("Nombre de jours : 19", "Taux journalier : 3000"), "cra.docx");

        // Emulate what the atelier UI does when the user clicks on B values:
        // the expected values get captured (including a provisional sequence number).
        svc.setExpectedValue("montant_ht",      "57000.00");
        svc.setExpectedValue("montant_tva",     "11400.00");
        svc.setExpectedValue("montant_ttc",     "68400.00");
        svc.setExpectedValue("numero_sequence", "FAC-2026-0001");

        byte[] pkg = svc.exportPackage();
        String pkgId = packageStore.importPackage(pkg);
        assertThat(pkgId).as("import after export with DOCX A").isNotBlank();
    }

    // Simulate a restart: create a second SigningService pointing at the same
    // data-dir. The on-disk signing.key/.pub must round-trip so the "new" key pair
    // matches the "old" one; a package signed before the restart imports after.
    @Test
    void docxA_exportBeforeRestart_importAfterRestart(@TempDir Path root) throws Exception {
        Path dataDir  = root.resolve("data");
        Path workDir  = root.resolve("atelier");
        java.nio.file.Files.createDirectories(dataDir);

        SigningService sigBefore = new SigningService(dataDir.toString());
        AtelierService svc = new AtelierService(workDir, sigBefore);
        String logic = LOGIC_WITH_SEQUENCE.replace(
            "\"Blocker CRA 10-field\"", "\"Blocker Restart " + java.util.UUID.randomUUID() + "\"");
        svc.updateLogicYaml(logic);
        svc.updateCustomerYaml(CUSTOMER);
        svc.loadDocumentA(buildDocx("Nombre de jours : 19", "Taux journalier : 3000"), "cra.docx");
        svc.setExpectedValue("montant_ht",  "57000.00");
        svc.setExpectedValue("montant_tva", "11400.00");
        svc.setExpectedValue("montant_ttc", "68400.00");
        byte[] pkg = svc.exportPackage();

        // "Restart" — new SigningService instance loads the same persisted keys
        SigningService sigAfter = new SigningService(dataDir.toString());
        assertThat(sigAfter.publicKeyBase64())
            .as("public key survives restart")
            .isEqualTo(sigBefore.publicKeyBase64());

        // Fresh PackageStore (with the "restarted" key) must import the package built before
        PackageStore storeAfter = new PackageStore(dataDir.toString(), sigAfter);
        String pkgId = storeAfter.importPackage(pkg);
        assertThat(pkgId).as("import after simulated restart").isNotBlank();
    }

    @Test
    void pdfA_exportThenImport_sameServer(@TempDir Path ws) throws Exception {
        AtelierService svc = new AtelierService(ws, signingService);

        String logic = LOGIC_WITH_SEQUENCE.replace(
            "\"Blocker CRA 10-field\"", "\"Blocker PDF " + java.util.UUID.randomUUID() + "\"");
        svc.updateLogicYaml(logic);
        svc.updateCustomerYaml(CUSTOMER);
        svc.loadDocumentA(buildPdf("Nombre de jours : 19", "Taux journalier : 3000"), "cra.pdf");

        svc.setExpectedValue("montant_ht",      "57000.00");
        svc.setExpectedValue("montant_tva",     "11400.00");
        svc.setExpectedValue("montant_ttc",     "68400.00");
        svc.setExpectedValue("numero_sequence", "FAC-2026-0001");

        byte[] pkg = svc.exportPackage();
        String pkgId = packageStore.importPackage(pkg);
        assertThat(pkgId).as("import after export with PDF A").isNotBlank();
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static byte[] buildDocx(String... lines) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildPdf(String... lines) throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream s = new PDPageContentStream(doc, page)) {
                s.beginText();
                s.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                s.newLineAtOffset(50, 750);
                boolean first = true;
                for (String line : lines) {
                    if (!first) s.newLineAtOffset(0, -18);
                    s.showText(line);
                    first = false;
                }
                s.endText();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }
}
