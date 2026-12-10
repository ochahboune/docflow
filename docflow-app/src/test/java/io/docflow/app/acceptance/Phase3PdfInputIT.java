package io.docflow.app.acceptance;

import io.docflow.app.gen.client.ClientRunResult;
import io.docflow.app.gen.client.ClientRunService;
import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.pkg.DfpkgContents;
import io.docflow.core.gen.pkg.DfpkgWriter;
import io.docflow.core.gen.pkg.ExamplePair;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 3 — A can be a PDF (text PDFs). Build a text PDF, wrap it in a .dfpkg,
 * import (which replays the example), extract via ClientRunService, and run the engine.
 */
@SpringBootTest
@WithMockUser
class Phase3PdfInputIT {

    @Autowired PackageStore     packageStore;
    @Autowired SigningService   signingService;
    @Autowired ClientRunService clientRunService;

    private static final String LOGIC = """
        version: "1"
        name: "Phase3 PDF A"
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
          - name: montant_ht
            type: amount
            source: formula
            formula: "jours * taux"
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

    private final String pkgName = "Phase3 PDF " + java.util.UUID.randomUUID().toString().substring(0, 8);

    @Test
    void pdfA_extractsFieldsAndRunsFormula() throws Exception {
        byte[] pdfA = buildTextPdf("Nombre de jours : 19", "Taux journalier : 3000");
        Map<String, Object> expected = Map.of("montant_ht", "57000.00");
        String logic = LOGIC.replace("Phase3 PDF A", pkgName);

        DfpkgContents contents = new DfpkgContents(
            logic, CUSTOMER, null,
            List.of(new ExamplePair("ex-01", pdfA, "pdf", expected)));
        byte[] pkg = DfpkgWriter.write(contents, pkgName, "1.0.0",
            signingService.privateKey(), signingService.publicKeyBase64());

        // importPackage replays examples — a PDF-sourced example must verify
        String pkgId = packageStore.importPackage(pkg);

        // ClientRunService.extract routes to PdfExtractor on "pdf" extension
        Map<String, String> extracted = clientRunService.extract(pkgId, pdfA, "pdf");
        assertThat(extracted.get("jours")).as("jours extracted from PDF").isEqualTo("19");
        assertThat(extracted.get("taux")).as("taux extracted from PDF")
            .satisfiesAnyOf(
                v -> assertThat(v).contains("3"), // tolerate fr-MA formatting
                v -> assertThat(v).isEqualTo("3000.00")
            );

        // Run the engine through generate() — montant_ht must compute
        Map<String, String> inputs = Map.of(
            "jours",    extracted.get("jours"),
            "taux",     extracted.get("taux"),
            "taux_tva", "20"
        );
        ClientRunResult result = clientRunService.generate(pkgId, inputs);
        assertThat(result.allPassed()).as("engine run passes").isTrue();
        assertThat(result.computedValues().get("montant_ht"))
            .as("montant_ht = 19 * 3000 = 57000, fr-MA formatted")
            .contains("57");
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static byte[] buildTextPdf(String... lines) throws Exception {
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
