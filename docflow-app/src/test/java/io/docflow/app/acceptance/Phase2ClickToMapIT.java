package io.docflow.app.acceptance;

import io.docflow.app.gen.atelier.AtelierService;
import io.docflow.app.gen.atelier.ClickBResult;
import io.docflow.core.gen.model.*;
import io.docflow.core.gen.reader.CustomerConfig;
import io.docflow.core.gen.reader.ReaderDef;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 2 — B becomes the template (click-to-map):
 * clicking a value in B must fully define the field (logic.yaml + customer.yaml
 * if applicable + template placeholder + expected value) without any manual YAML editing.
 */
class Phase2ClickToMapIT {

    private static final String EMPTY_LOGIC = """
        version: "1"
        name: "Test"
        fields: []
        checks: []
        """;
    private static final String EMPTY_CUSTOMER = """
        version: "1"
        readers: []
        collection_readers: []
        """;

    // ── a: clicked value is in doc A → FROM_A field + reader created ──────────

    @Test
    void clickB_valueInDocA_createsFromAFieldAndReader(@TempDir Path ws) throws Exception {
        AtelierService svc = new AtelierService(ws);
        svc.updateLogicYaml(EMPTY_LOGIC);
        svc.updateCustomerYaml(EMPTY_CUSTOMER);
        // Doc A has a line "Nombre de jours : 19"
        svc.loadDocumentA(buildDocx("Nombre de jours : 19", "Taux journalier : 3000"), "cra.docx");
        // Template has the value "19" that the user wants to map
        svc.loadDocumentB(buildDocx("Jours facturés : 19"), "template.docx");

        ClickBResult r = svc.defineFieldFromBClick("jours", "19");

        assertThat(r.source()).as("source").isEqualTo("from_a");
        assertThat(r.fieldCreated()).isTrue();
        assertThat(r.readerCreated()).isTrue();

        // logic.yaml now has `jours` as from_a
        TransformLogic logic = TransformLogic.parse(svc.getLogicYaml());
        FieldDef jours = logic.getFields().stream()
            .filter(f -> "jours".equals(f.getName())).findFirst().orElseThrow();
        assertThat(jours.getSource()).isEqualTo(FieldSource.FROM_A);

        // customer.yaml now has a reader with label "Nombre de jours"
        CustomerConfig cfg = CustomerConfig.parse(svc.getCustomerYaml());
        ReaderDef reader = cfg.getReaders().stream()
            .filter(x -> "jours".equals(x.getField())).findFirst().orElseThrow();
        assertThat(reader.getLabel()).isEqualTo("Nombre de jours");

        // Template now contains {{jours}} instead of raw "19"
        String tpl = readDocxText(Files.readAllBytes(ws.resolve("template.docx")));
        assertThat(tpl).contains("{{jours}}").doesNotContain("19");
    }

    // ── b: clicked value is NOT in doc A → INPUT field with default ──────────

    @Test
    void clickB_valueNotInDocA_createsInputFieldWithDefault(@TempDir Path ws) throws Exception {
        AtelierService svc = new AtelierService(ws);
        svc.updateLogicYaml(EMPTY_LOGIC);
        svc.updateCustomerYaml(EMPTY_CUSTOMER);
        svc.loadDocumentA(buildDocx("Nombre de jours : 19"), "cra.docx");
        svc.loadDocumentB(buildDocx("Numéro facture : FAC-2026-001"), "template.docx");

        ClickBResult r = svc.defineFieldFromBClick("numero_facture", "FAC-2026-001");

        assertThat(r.source()).as("source").isEqualTo("input");
        assertThat(r.fieldCreated()).isTrue();
        assertThat(r.readerCreated()).isFalse();

        TransformLogic logic = TransformLogic.parse(svc.getLogicYaml());
        FieldDef f = logic.getFields().stream()
            .filter(x -> "numero_facture".equals(x.getName())).findFirst().orElseThrow();
        assertThat(f.getSource()).isEqualTo(FieldSource.INPUT);
        assertThat(f.getDefaultValue()).isEqualTo("FAC-2026-001");

        // customer.yaml readers list stays empty
        CustomerConfig cfg = CustomerConfig.parse(svc.getCustomerYaml());
        assertThat(cfg.getReaders()).isEmpty();

        String tpl = readDocxText(Files.readAllBytes(ws.resolve("template.docx")));
        assertThat(tpl).contains("{{numero_facture}}").doesNotContain("FAC-2026-001");
    }

    // ── c: clicking a field that already exists → no duplicate, placeholder still inserted ─

    @Test
    void clickB_fieldAlreadyExists_noDuplicate(@TempDir Path ws) throws Exception {
        AtelierService svc = new AtelierService(ws);
        String preexistingLogic = """
            version: "1"
            name: "Test"
            fields:
              - name: jours
                type: number
                source: from_a
            checks: []
            """;
        svc.updateLogicYaml(preexistingLogic);
        svc.updateCustomerYaml(EMPTY_CUSTOMER);
        svc.loadDocumentA(buildDocx("Nombre de jours : 19"), "cra.docx");
        svc.loadDocumentB(buildDocx("Jours : 19"), "template.docx");

        ClickBResult r = svc.defineFieldFromBClick("jours", "19");

        assertThat(r.fieldCreated()).as("existing field → not re-created").isFalse();
        assertThat(r.readerCreated()).isFalse();

        TransformLogic logic = TransformLogic.parse(svc.getLogicYaml());
        long count = logic.getFields().stream()
            .filter(f -> "jours".equals(f.getName())).count();
        assertThat(count).as("no duplicate `jours`").isEqualTo(1);

        // Placeholder still inserted
        String tpl = readDocxText(Files.readAllBytes(ws.resolve("template.docx")));
        assertThat(tpl).contains("{{jours}}");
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

    private static String readDocxText(byte[] bytes) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (XWPFDocument d = new XWPFDocument(new java.io.ByteArrayInputStream(bytes))) {
            for (var p : d.getParagraphs()) sb.append(p.getText()).append('\n');
        }
        return sb.toString();
    }
}
