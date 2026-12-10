package io.docflow.app.acceptance;

import io.docflow.app.gen.client.ClientRunService;
import io.docflow.app.gen.client.RenderResult;
import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.pkg.DfpkgContents;
import io.docflow.core.gen.pkg.DfpkgWriter;
import io.docflow.core.gen.pkg.ExamplePair;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 4 — Output always DOCX + PDF.
 *
 * <p>renderAndAllocate must eagerly convert the DOCX to PDF so downloads are
 * instant for both formats. When LibreOffice isn't installed, the PDF is
 * gracefully absent (null) — DOCX is still produced and the flow still works.</p>
 */
@SpringBootTest
@WithMockUser
class Phase4DocxPdfOutputIT {

    @Autowired PackageStore     packageStore;
    @Autowired SigningService   signingService;
    @Autowired ClientRunService clientRunService;

    private static final String LOGIC = """
        version: "1"
        name: "Phase4 PDF out"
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

    private final String pkgName = "Phase4 PDF " + UUID.randomUUID().toString().substring(0, 8);

    @Test
    void renderAndAllocate_producesDocx_pdfEagerWhenLibreOfficeAvailable() throws Exception {
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        byte[] template = buildDocx("Montant HT : {{montant_ht}}");
        Map<String, Object> expected = Map.of("montant_ht", "57000.00");
        String logic = LOGIC.replace("Phase4 PDF out", pkgName);

        DfpkgContents contents = new DfpkgContents(
            logic, CUSTOMER, template,
            List.of(new ExamplePair("ex-01", docA, "docx", expected)));
        byte[] pkg = DfpkgWriter.write(contents, pkgName, "1.0.0",
            signingService.privateKey(), signingService.publicKeyBase64());
        String pkgId = packageStore.importPackage(pkg);

        Map<String, String> inputs = Map.of(
            "jours",    "19",
            "taux",     "3000.00",
            "taux_tva", "20"
        );
        RenderResult rr = clientRunService.renderAndAllocate(pkgId, inputs);

        assertThat(rr.docxBytes()).as("DOCX always produced when template present").isNotNull();

        // PDF: eagerly produced when LibreOffice is installed; null otherwise.
        // When present, pdfBytes must start with the %PDF magic header.
        if (rr.pdfBytes() != null) {
            assertThat(rr.pdfBytes().length).as("non-empty PDF").isGreaterThan(100);
            String magic = new String(rr.pdfBytes(), 0, 4);
            assertThat(magic).as("PDF magic header").isEqualTo("%PDF");

            // downloadPdf reads the cached file (no re-conversion → fast)
            long start = System.nanoTime();
            byte[] cached = clientRunService.downloadPdf(pkgId, rr.sequence());
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertThat(cached).as("cached PDF available").isNotNull();
            assertThat(elapsedMs).as("cached PDF retrieved quickly (no re-conversion)").isLessThan(1000);
        } else {
            // LibreOffice not available: downloadPdf will trigger conversion on demand,
            // which may also return null — both outcomes are acceptable.
            Assumptions.assumeTrue(false, "LibreOffice not installed — PDF generation skipped");
        }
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
