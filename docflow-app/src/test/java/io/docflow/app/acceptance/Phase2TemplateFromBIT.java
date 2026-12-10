package io.docflow.app.acceptance;

import io.docflow.app.gen.atelier.AtelierService;
import io.docflow.app.gen.atelier.ClickBResult;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 2 (part 2): "B becomes the template".
 * Uploading B attendu must also materialise template.docx; subsequent clicks
 * modify the template only, leaving the B-attendu bytes as the golden copy
 * for test comparison.
 */
class Phase2TemplateFromBIT {

    @Test
    void uploadingBAttendu_alsoSeedsTheTemplate_andClicksModifyOnlyTheTemplate(@TempDir Path ws) throws Exception {
        AtelierService svc = new AtelierService(ws);
        svc.updateLogicYaml("""
            version: "1"
            name: "Phase2 B template"
            fields: []
            checks: []
            """);
        svc.updateCustomerYaml("""
            version: "1"
            readers: []
            collection_readers: []
            """);
        // Doc A line so "19" is recognised as present in A → FROM_A on click
        svc.loadDocumentA(buildDocx("Nombre de jours : 19"), "cra.docx");

        // Upload B attendu ONLY — no separate "Modèle Word" upload
        byte[] bAttendu = buildDocx("Jours facturés : 19", "Montant HT : 57 000,00");
        svc.loadDocumentBExpected(bAttendu, "facture-attendue.docx");

        // 1) template.docx must exist and start as a copy of B attendu
        Path tpl = ws.resolve("template.docx");
        assertThat(tpl).as("template auto-seeded from B attendu").exists();
        byte[] tplInitial = Files.readAllBytes(tpl);
        assertThat(tplInitial)
            .as("template bytes = B attendu bytes before any click")
            .isEqualTo(bAttendu);

        // 2) Click on a value in B → replace in TEMPLATE only, B attendu unchanged
        ClickBResult r = svc.defineFieldFromBClick("jours", "19");
        assertThat(r.fieldCreated()).isTrue();
        assertThat(r.source()).isEqualTo("from_a");

        String tplText = readDocxText(Files.readAllBytes(tpl));
        assertThat(tplText).contains("{{jours}}").doesNotContain("Jours facturés : 19");

        // B attendu bytes must NOT have been modified — it's the oracle for test comparison
        Path bExpectedFile = ws.resolve("doc-b-expected.docx");
        assertThat(bExpectedFile).exists();
        byte[] bExpectedAfter = Files.readAllBytes(bExpectedFile);
        assertThat(bExpectedAfter)
            .as("B attendu bytes untouched by click (oracle preserved)")
            .isEqualTo(bAttendu);
    }

    @Test
    void uploadingPdfBAttendu_doesNotTouchTemplate(@TempDir Path ws) throws Exception {
        AtelierService svc = new AtelierService(ws);
        // Upload a fake PDF as "B attendu" — template.docx must NOT be created
        // (DOCX is the only format that hosts {{field}} placeholders).
        byte[] pdf = "%PDF-1.4\n%fake\n".getBytes();
        svc.loadDocumentBExpected(pdf, "facture.pdf");
        assertThat(ws.resolve("template.docx"))
            .as("template.docx not created for PDF B attendu")
            .doesNotExist();
    }

    private static byte[] buildDocx(String... lines) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static String readDocxText(byte[] bytes) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (XWPFDocument d = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            for (var p : d.getParagraphs()) sb.append(p.getText()).append('\n');
        }
        return sb.toString();
    }
}
