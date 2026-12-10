package io.docflow.app.gen.atelier;

import io.docflow.core.gen.model.*;
import io.docflow.core.gen.reader.CustomerConfig;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Phase 2f — the defineField endpoint: no inference, 4 explicit source choices.
 */
class DefineFieldTest {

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

    @Test
    void fromA_withExplicitDocALine_createsReaderAndFromAField(@TempDir Path ws) throws Exception {
        AtelierService svc = freshWorkspace(ws, "Nombre de jours : 19");
        DefineFieldRequest req = new DefineFieldRequest(
            "jours", "from_a", "19", "number",
            "Nombre de jours : 19", null, null, null);

        ClickBResult r = svc.defineField(req);
        assertThat(r.source()).isEqualTo("from_a");
        assertThat(r.readerCreated()).isTrue();

        TransformLogic logic = TransformLogic.parse(svc.getLogicYaml());
        assertThat(logic.getFields()).singleElement()
            .matches(f -> "jours".equals(f.getName()) && f.getSource() == FieldSource.FROM_A);
        CustomerConfig cfg = CustomerConfig.parse(svc.getCustomerYaml());
        assertThat(cfg.getReaders()).singleElement()
            .matches(x -> "jours".equals(x.getField()) && "Nombre de jours".equals(x.getLabel()));
    }

    @Test
    void fromA_withoutDocALine_autoSearchesExampleA(@TempDir Path ws) throws Exception {
        AtelierService svc = freshWorkspace(ws, "Taux journalier : 3000");
        DefineFieldRequest req = new DefineFieldRequest(
            "taux", "from_a", "3000", "amount",
            /* docALineText */ null, null, null, null);

        ClickBResult r = svc.defineField(req);
        assertThat(r.source()).isEqualTo("from_a");
        assertThat(r.readerCreated()).isTrue();
        CustomerConfig cfg = CustomerConfig.parse(svc.getCustomerYaml());
        assertThat(cfg.getReaders().get(0).getLabel()).isEqualTo("Taux journalier");
    }

    @Test
    void formula_createsFormulaField_noReader(@TempDir Path ws) throws Exception {
        AtelierService svc = freshWorkspace(ws, "no doc A content");
        DefineFieldRequest req = new DefineFieldRequest(
            "montant_ht", "formula", "57000", "amount",
            null, "jours * taux", null, null);

        ClickBResult r = svc.defineField(req);
        assertThat(r.source()).isEqualTo("formula");
        assertThat(r.readerCreated()).isFalse();

        TransformLogic logic = TransformLogic.parse(svc.getLogicYaml());
        FieldDef f = logic.getFields().get(0);
        assertThat(f.getSource()).isEqualTo(FieldSource.FORMULA);
        assertThat(f.getFormula()).isEqualTo("jours * taux");
    }

    @Test
    void formula_missingExpression_throws(@TempDir Path ws) throws Exception {
        AtelierService svc = freshWorkspace(ws, "");
        DefineFieldRequest req = new DefineFieldRequest(
            "x", "formula", "57000", "amount", null, null, null, null);
        assertThatThrownBy(() -> svc.defineField(req))
            .isInstanceOf(AtelierException.class)
            .hasMessageContaining("Formule");
    }

    @Test
    void input_usesClickedValueAsDefault(@TempDir Path ws) throws Exception {
        AtelierService svc = freshWorkspace(ws, "");
        DefineFieldRequest req = new DefineFieldRequest(
            "date_facture", "input", "30/11/2026", "date",
            null, null, null, null);

        ClickBResult r = svc.defineField(req);
        TransformLogic logic = TransformLogic.parse(svc.getLogicYaml());
        FieldDef f = logic.getFields().get(0);
        assertThat(f.getSource()).isEqualTo(FieldSource.INPUT);
        assertThat(f.getDefaultValue()).isEqualTo("30/11/2026");
    }

    @Test
    void sequence_autoDetectsFormat(@TempDir Path ws) throws Exception {
        AtelierService svc = freshWorkspace(ws, "");
        DefineFieldRequest req = new DefineFieldRequest(
            "numero_facture", "sequence", "FAC-2026-0001", "id",
            null, null, null, null);

        ClickBResult r = svc.defineField(req);
        TransformLogic logic = TransformLogic.parse(svc.getLogicYaml());
        FieldDef f = logic.getFields().get(0);
        assertThat(f.getSource()).isEqualTo(FieldSource.SEQUENCE);
        assertThat(f.getFormat()).isEqualTo("FAC-{yyyy}-{seq:4}");
    }

    @Test
    void sequenceFormatDetection_coversThreeDigitSeqAndTwoDigitYear() {
        assertThat(AtelierService.detectSequenceFormat("INV-2026-123")).isEqualTo("INV-{yyyy}-{seq:3}");
        assertThat(AtelierService.detectSequenceFormat("Q1-00042")).isEqualTo("Q1-{seq:5}");
        assertThat(AtelierService.detectSequenceFormat("FAC-0001")).isEqualTo("FAC-{seq:4}");
    }

    @Test
    void duplicateField_isSkipped_notDuplicated(@TempDir Path ws) throws Exception {
        AtelierService svc = freshWorkspace(ws, "");
        DefineFieldRequest a = new DefineFieldRequest(
            "jours", "input", "19", "number", null, null, null, null);
        svc.defineField(a);
        DefineFieldRequest b = new DefineFieldRequest(
            "jours", "formula", "20", "number", null, "1+1", null, null);
        ClickBResult r = svc.defineField(b);
        assertThat(r.fieldCreated()).as("second call — not re-created").isFalse();
        TransformLogic logic = TransformLogic.parse(svc.getLogicYaml());
        long count = logic.getFields().stream().filter(f -> "jours".equals(f.getName())).count();
        assertThat(count).isEqualTo(1);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static AtelierService freshWorkspace(Path ws, String docALine) throws Exception {
        AtelierService svc = new AtelierService(ws);
        svc.updateLogicYaml(EMPTY_LOGIC);
        svc.updateCustomerYaml(EMPTY_CUSTOMER);
        if (docALine != null && !docALine.isBlank()) {
            svc.loadDocumentA(buildDocx(docALine), "cra.docx");
        }
        // Minimal template so insertPlaceholder has something to modify
        svc.loadDocumentB(buildDocx("Facture — placeholder"), "template.docx");
        return svc;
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
