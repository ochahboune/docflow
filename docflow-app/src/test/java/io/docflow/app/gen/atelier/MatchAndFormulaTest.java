package io.docflow.app.gen.atelier;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 2f helpers — match-in-A (for the [Document A] choice highlight),
 * check-formula (live evaluation shown inside the [Formule] dialog).
 */
class MatchAndFormulaTest {

    @Test
    void matchInA_findsLinesContainingValue_withCharRange(@TempDir Path ws) throws Exception {
        AtelierService svc = emptyWorkspace(ws);
        svc.loadDocumentA(buildDocx(
            "Client : Atlas Conseil SARL",
            "Nombre de jours : 19",
            "Taux journalier : 3000",
            "Observations : facturation 19 jours"  // "19" appears twice
        ), "cra.docx");

        List<Map<String, Object>> matches = svc.findMatchesInDocA("19");
        assertThat(matches).hasSize(2);
        assertThat(matches.get(0).get("lineText")).isEqualTo("Nombre de jours : 19");
        assertThat(matches.get(0).get("start")).isEqualTo(18); // char offset of "19"
        assertThat(matches.get(1).get("lineText")).isEqualTo("Observations : facturation 19 jours");
    }

    @Test
    void matchInA_emptyValue_returnsEmpty(@TempDir Path ws) throws Exception {
        AtelierService svc = emptyWorkspace(ws);
        svc.loadDocumentA(buildDocx("Nombre : 19"), "cra.docx");
        assertThat(svc.findMatchesInDocA("")).isEmpty();
    }

    @Test
    void checkFormula_evaluatesAgainstExtractedA_matchesExpected(@TempDir Path ws) throws Exception {
        AtelierService svc = emptyWorkspace(ws);
        svc.updateLogicYaml("""
            version: "1"
            name: "Test"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: taux
                type: amount
                source: from_a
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

        Map<String, Object> result = svc.checkFormulaAgainstEx01("jours * taux", "57000.00");
        assertThat(result.get("matches")).as("57000 matches expected").isEqualTo(Boolean.TRUE);
        assertThat(result.get("computed").toString()).startsWith("57000");

        Map<String, Object> wrong = svc.checkFormulaAgainstEx01("jours + taux", "57000.00");
        assertThat(wrong.get("matches")).as("3019 != expected 57000").isEqualTo(Boolean.FALSE);
        assertThat(wrong.get("computed").toString()).startsWith("3019");
    }

    private static AtelierService emptyWorkspace(Path ws) throws Exception {
        AtelierService svc = new AtelierService(ws);
        svc.updateLogicYaml("version: \"1\"\nname: \"Test\"\nfields: []\nchecks: []\n");
        svc.updateCustomerYaml("version: \"1\"\nreaders: []\ncollection_readers: []\n");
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
