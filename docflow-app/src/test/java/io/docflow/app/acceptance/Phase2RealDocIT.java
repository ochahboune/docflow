package io.docflow.app.acceptance;

import io.docflow.app.gen.atelier.AtelierService;
import io.docflow.app.gen.atelier.DefineFieldRequest;
import io.docflow.app.gen.atelier.TestReport;
import io.docflow.app.gen.client.ClientRunService;
import io.docflow.app.gen.client.RenderResult;
import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.signing.SigningService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 2f real-document test: A is a TEXT PDF, B is a DOCX with a header
 * line, a multi-line address block and a 4-column table. After clicks on
 * three values, the rendered DOCX must preserve EVERY non-clicked
 * paragraph / cell byte-identically.
 */
@SpringBootTest
@WithMockUser
class Phase2RealDocIT {

    @Autowired SigningService   signingService;
    @Autowired PackageStore     packageStore;
    @Autowired ClientRunService clientRunService;

    @Test
    void pdfA_complexB_nonClickedLinesPreserved(@TempDir Path ws) throws Exception {
        AtelierService svc = new AtelierService(ws, signingService);
        svc.updateLogicYaml("""
            version: "1"
            name: "Phase2 RealDoc %s"
            fields: []
            checks: []
            """.formatted(java.util.UUID.randomUUID().toString().substring(0, 8)));
        svc.updateCustomerYaml("""
            version: "1"
            readers: []
            collection_readers: []
            """);

        // PDF A: contains the three values the user will click in B
        byte[] pdfA = buildPdf(
            "CRA — Prestation Novembre 2026",
            "Numéro de référence : REF-2026-0042",
            "Date : 30/11/2026",
            "Montant TTC : 68 400,00"
        );
        svc.loadDocumentA(pdfA, "cra-novembre.pdf");

        // B: header + address block + 4-column table + a summary line.
        byte[] bDocx = buildComplexB();
        svc.loadDocumentBExpected(bDocx, "facture-attendue.docx");

        // Click exactly three values. Everything else must survive untouched.
        svc.defineField(fromAAuto("numero_facture", "REF-2026-0042", "id"));
        svc.defineField(fromAAuto("date_facture",   "30/11/2026",    "date"));
        svc.defineField(fromAAuto("montant_ttc",    "68 400,00",     "amount"));

        TestReport report = svc.runAllTests().get(0);
        if (!report.allPassed()) {
            String dump = report.fields().stream()
                .map(f -> f.fieldName() + "(" + f.source() + ")"
                    + " computed=" + f.computedValue() + " expected=" + f.expectedValue()
                    + " matched=" + f.matched() + " err=" + f.error())
                .reduce((a, b) -> a + "; " + b).orElse("<no fields>");
            assertThat(report.allPassed())
                .as("3 clicked fields all match ; details: " + dump).isTrue();
        }

        byte[] pkg = svc.exportPackage();
        String pkgId = packageStore.importPackage(pkg);

        // Render — same inputs as the A extraction would feed (we pass them
        // explicitly to keep the test hermetic).
        Map<String, String> inputs = Map.of(
            "numero_facture", "REF-2026-0042",
            "date_facture",   "30/11/2026",
            "montant_ttc",    "68 400,00"
        );
        RenderResult rr = clientRunService.renderAndAllocate(pkgId, inputs);
        assertThat(rr.docxBytes()).isNotNull();

        // Extract every paragraph + every table cell from the ORIGINAL B and
        // from the RENDERED DOCX; the only values that may differ are the
        // three we clicked.
        List<String> bLines      = allTextUnits(bDocx);
        List<String> renderedLines = allTextUnits(rr.docxBytes());
        assertThat(renderedLines).as("line count preserved").hasSameSizeAs(bLines);

        // Values the user explicitly re-mapped — allow those to differ.
        List<String> clickedValues = List.of("REF-2026-0042", "30/11/2026", "68 400,00");
        for (int i = 0; i < bLines.size(); i++) {
            String b = bLines.get(i);
            boolean containsClicked = clickedValues.stream().anyMatch(b::contains);
            if (containsClicked) continue;      // might differ, that's OK
            assertThat(renderedLines.get(i))
                .as("non-clicked line %d must be byte-identical: \"%s\"", i, b)
                .isEqualTo(b);
        }
    }

    // ── fixtures ──────────────────────────────────────────────────────────────

    /** Builds a DOCX with a header paragraph, a 3-line address block, then
     *  a 4-column table (header row + one data row), then a summary line. */
    private static byte[] buildComplexB() throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            // Header
            doc.createParagraph().createRun().setText("FACTURATION — ARYAMIND SARL");

            // Address block (3 paragraphs)
            doc.createParagraph().createRun().setText("Casablanca, Maroc");
            doc.createParagraph().createRun().setText("Siège : 123, Boulevard Zerktouni");
            doc.createParagraph().createRun().setText("ICE : 001200000000111");

            // Blank line for spacing
            doc.createParagraph().createRun().setText("");

            // 4-column table: Numéro | Date | Désignation | Montant TTC
            XWPFTable table = doc.createTable(2, 4);
            table.getRow(0).getCell(0).setText("Numéro");
            table.getRow(0).getCell(1).setText("Date");
            table.getRow(0).getCell(2).setText("Désignation");
            table.getRow(0).getCell(3).setText("Montant TTC");

            table.getRow(1).getCell(0).setText("REF-2026-0042");
            table.getRow(1).getCell(1).setText("30/11/2026");
            table.getRow(1).getCell(2).setText("Prestation Novembre 2026");
            table.getRow(1).getCell(3).setText("68 400,00");

            // Summary line
            doc.createParagraph().createRun().setText("Règlement par virement sous 30 jours.");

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

    /** Flattens a DOCX into a list of text units: every paragraph + every
     *  table cell (row by row, column by column). */
    private static List<String> allTextUnits(byte[] bytes) throws Exception {
        List<String> out = new ArrayList<>();
        try (XWPFDocument d = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            for (var body : d.getBodyElements()) {
                if (body instanceof XWPFParagraph p) {
                    out.add(p.getText());
                } else if (body instanceof XWPFTable t) {
                    for (XWPFTableRow r : t.getRows()) {
                        for (XWPFTableCell c : r.getTableCells()) {
                            out.add(c.getText());
                        }
                    }
                }
            }
        }
        return out;
    }

    private static DefineFieldRequest fromAAuto(String name, String value, String typeHint) {
        return new DefineFieldRequest(name, "from_a", value, typeHint, null, null, null, null);
    }
}
