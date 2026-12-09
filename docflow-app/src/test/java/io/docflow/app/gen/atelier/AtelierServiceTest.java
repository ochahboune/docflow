package io.docflow.app.gen.atelier;

import io.docflow.core.gen.model.FieldSource;
import io.docflow.core.gen.model.FieldType;
import io.docflow.core.gen.reader.ReaderDef;
import io.docflow.core.gen.reader.ReaderWhere;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class AtelierServiceTest {

    @TempDir Path tempDir;
    AtelierService service;

    @BeforeEach
    void setUp() { service = new AtelierService(tempDir); }

    // ---- 1. good config → all tests pass → export enabled ------------------

    @Test
    void goodConfig_allTestsPass_exportEnabled() throws Exception {
        // Doc A: "Nombre de jours : 19\nTaux journalier : 3000"
        byte[] docA = docxWithLines("Nombre de jours : 19", "Taux journalier : 3000");

        String logicYaml = """
            version: "1"
            name: "Test"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: taux
                type: amount
                source: from_a
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours * taux"
            checks: []
            """;

        String customerYaml = """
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

        // Expected B values (what we claim B contains)
        // 19 * 3000 = 57000.00
        service.loadDocumentA(docA, "cra.docx");
        service.updateLogicYaml(logicYaml);
        service.updateCustomerYaml(customerYaml);
        service.setExpectedValue("montant_ht", new BigDecimal("57000.00"));

        TestReport report = service.runTest();

        assertThat(report.allPassed()).isTrue();
        assertThat(report.exportEnabled()).isTrue();
        assertThat(report.fieldResult("montant_ht").matched()).isTrue();
    }

    // ---- 2. wrong formula → export disabled (throws at save time with Point 4a) ---

    @Test
    void badFormula_testFails_exportDisabled() {
        // With Point 4a, unknown field references are caught at YAML save time
        String logicYaml = """
            version: "1"
            name: "Test"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours * undefined_field"
            checks: []
            """;

        // updateLogicYaml must throw AtelierException for unknown field reference
        // (export is disabled because yaml is not saved)
        assertThatThrownBy(() -> service.updateLogicYaml(logicYaml))
            .isInstanceOf(AtelierException.class)
            .hasMessageContaining("undefined_field")
            .hasMessageContaining("montant_ht");
    }

    // ---- 3. schema error → French message with line number -----------------

    @Test
    void badYaml_frenchErrorWithLineNumber() {
        String badYaml = """
            version: "1"
            fields:
              - name: test
                type: [invalid list here
            """;

        assertThatThrownBy(() -> service.updateLogicYaml(badYaml))
            .isInstanceOf(AtelierException.class)
            .hasMessageContaining("YAML")
            .hasMessageContaining("ligne");
    }

    // ---- 4. click-to-map creates a working reader --------------------------

    @Test
    void clickToMap_createsWorkingReader() throws Exception {
        byte[] docA = docxWithLines("Nombre de jours : 19");
        service.loadDocumentA(docA, "cra.docx");

        // Simulate user clicking "19" on line "Nombre de jours : 19"
        ReaderDef reader = service.createReaderFromClick(
            "jours",
            "Nombre de jours : 19",  // full line text
            "19"                      // clicked text
        );

        assertThat(reader.getLabel()).isEqualTo("Nombre de jours");
        assertThat(reader.getWhere()).isEqualTo(ReaderWhere.SAME_LINE);
        assertThat(reader.getType()).isIn(FieldType.NUMBER, FieldType.AMOUNT);

        // Verify the reader actually extracts the right value from doc A
        service.updateCustomerYaml("""
            version: "1"
            readers:
              - field: jours
                label: "%s"
                where: %s
                type: %s
            collection_readers: []
            """.formatted(
                reader.getLabel(),
                reader.getWhere().name().toLowerCase(),
                reader.getType().name().toLowerCase()
            ));
        service.updateLogicYaml("""
            version: "1"
            name: "t"
            fields:
              - name: jours
                type: number
                source: from_a
            checks: []
            """);

        TestReport report = service.runTest();
        Object extracted = report.extractedValues().get("jours");
        assertThat(extracted).isNotNull();
        // Should have extracted something ≈ 19
        assertThat(extracted.toString()).contains("19");
    }

    // ---- 5. addExample → second example auto-computed -----------------------

    @Test
    void addExample_secondExample_appearsInList() throws Exception {
        byte[] docA1 = docxWithLines("Nombre de jours : 19", "Taux journalier : 3000");
        byte[] docA2 = docxWithLines("Nombre de jours : 10", "Taux journalier : 3000");

        String logicYaml = """
            version: "1"
            name: "CRA → Facture"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: taux
                type: amount
                source: from_a
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours * taux"
            checks: []
            """;
        String customerYaml = """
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

        service.loadDocumentA(docA1, "cra1.docx");
        service.updateLogicYaml(logicYaml);
        service.updateCustomerYaml(customerYaml);
        service.setExpectedValue("montant_ht", new BigDecimal("57000.00")); // 19*3000

        service.addExample(docA2, "cra2.docx"); // 10*3000 = 30000, auto-computed

        assertThat(service.listExamples()).containsExactly("ex-01", "ex-02");
    }

    // ---- 6. runAllTests → all pass, export enabled --------------------------

    @Test
    void runAllTests_allPass_exportEnabled() throws Exception {
        byte[] docA1 = docxWithLines("Nombre de jours : 19", "Taux journalier : 3000");
        byte[] docA2 = docxWithLines("Nombre de jours : 10", "Taux journalier : 3000");

        String logicYaml = """
            version: "1"
            name: "CRA → Facture"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: taux
                type: amount
                source: from_a
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours * taux"
            checks: []
            """;
        String customerYaml = """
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

        service.loadDocumentA(docA1, "cra1.docx");
        service.updateLogicYaml(logicYaml);
        service.updateCustomerYaml(customerYaml);
        service.setExpectedValue("montant_ht", new BigDecimal("57000.00"));
        service.addExample(docA2, "cra2.docx");

        var reports = service.runAllTests();
        assertThat(reports).hasSize(2);
        assertThat(reports.stream().allMatch(TestReport::allPassed)).isTrue();
    }

    // ---- 7. wrong expected in ex-02 → not all pass → export blocked ---------

    @Test
    void runAllTests_oneFails_exportBlocked() throws Exception {
        byte[] docA1 = docxWithLines("Nombre de jours : 19", "Taux journalier : 3000");
        byte[] docA2 = docxWithLines("Nombre de jours : 10", "Taux journalier : 3000");

        String logicYaml = """
            version: "1"
            name: "CRA → Facture"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: taux
                type: amount
                source: from_a
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours * taux"
            checks: []
            """;
        String customerYaml = """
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

        service.loadDocumentA(docA1, "cra1.docx");
        service.updateLogicYaml(logicYaml);
        service.updateCustomerYaml(customerYaml);
        service.setExpectedValue("montant_ht", new BigDecimal("57000.00"));
        service.addExample(docA2, "cra2.docx");
        // Override ex-02 expected to wrong value
        service.setExpectedValue("ex-02", "montant_ht", new BigDecimal("99999.00"));

        var reports = service.runAllTests();
        assertThat(reports.stream().anyMatch(r -> !r.allPassed())).isTrue();
        assertThatThrownBy(service::exportPackage)
            .isInstanceOf(AtelierException.class)
            .hasMessageContaining("Export impossible");
    }

    // ---- 5. no expected values → test fails, export disabled (bug 4) ----------

    @Test
    void runTest_emptyExpected_failsWithAttenduMessage() throws Exception {
        byte[] docA = docxWithLines("Nombre de jours : 19", "Taux journalier : 3000");

        String logicYaml = """
            version: "1"
            name: "Test"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours * 3000"
            checks: []
            """;
        String customerYaml = """
            version: "1"
            readers:
              - field: jours
                label: "Nombre de jours"
                where: same_line
                type: number
            collection_readers: []
            """;

        service.loadDocumentA(docA, "cra.docx");
        service.updateLogicYaml(logicYaml);
        service.updateCustomerYaml(customerYaml);
        // No expected values set at all

        TestReport report = service.runTest();

        assertThat(report.allPassed()).isFalse();
        assertThat(report.exportEnabled()).isFalse();
        assertThat(report.fields()).anyMatch(f -> f.error() != null && f.error().contains("attendu"));
    }

    // ---- Point 1a: wrong formula → calculé / attendu message -------------------
    @Test
    void wrongFormula_reportsFail_withCalcVsAttenduMessage() throws Exception {
        byte[] docA = docxWithLines("Nombre de jours : 19", "Taux journalier : 3000");
        service.loadDocumentA(docA, "cra.docx");
        service.updateLogicYaml("""
            version: "1"
            name: "Test"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: taux
                type: amount
                source: from_a
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours + taux"
            checks: []
            """);
        service.updateCustomerYaml("""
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
        service.setExpectedValue("montant_ht", new BigDecimal("57000.00"));

        TestReport report = service.runTest();

        assertThat(report.allPassed()).isFalse();
        FieldResult fr = report.fieldResult("montant_ht");
        assertThat(fr.matched()).isFalse();
        assertThat(fr.error()).contains("calculé");
        // 19 + 3000 = 3019; error must mention the computed value
        assertThat(fr.error()).containsAnyOf("3019", "3 019");
        // and the expected value
        assertThat(fr.error()).containsAnyOf("57000", "57 000");
    }

    // ---- Point 1b: formula field missing from expected → non vérifié ------------
    @Test
    void formulaFieldMissingFromExpected_reportedAsNonVerifie() throws Exception {
        byte[] docA = docxWithLines("Nombre de jours : 19", "Taux journalier : 3000");
        service.loadDocumentA(docA, "cra.docx");
        service.updateLogicYaml("""
            version: "1"
            name: "Test"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: taux
                type: amount
                source: from_a
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours * taux"
            checks: []
            """);
        service.updateCustomerYaml("""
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
        // Only set expected for jours (from_a) — montant_ht (formula) is missing
        service.setExpectedValue("jours", 19);

        TestReport report = service.runTest();

        assertThat(report.allPassed()).isFalse();
        // montant_ht is formula and not in expected → non vérifié
        FieldResult montant = report.fieldResult("montant_ht");
        assertThat(montant.matched()).isFalse();
        assertThat(montant.error()).contains("non vérifié");
    }

    // ---- Point 1c: fr-MA normalization in comparison ----------------------------
    @Test
    void valuesMatch_frMANormalization_compares57000() throws Exception {
        byte[] docA = docxWithLines("Nombre de jours : 19", "Taux journalier : 3000");
        service.loadDocumentA(docA, "cra.docx");
        service.updateLogicYaml("""
            version: "1"
            name: "Test"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: taux
                type: amount
                source: from_a
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours * taux"
            checks: []
            """);
        service.updateCustomerYaml("""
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
        // Set expected as fr-MA string "57 000,00" (regular space) — engine computes BigDecimal 57000
        service.setExpectedValue("montant_ht", "57 000,00");

        TestReport report = service.runTest();

        assertThat(report.allPassed()).isTrue();
        assertThat(report.fieldResult("montant_ht").matched()).isTrue();
    }

    // ---- Point 3: equals check accepts expressions ------------------------------
    @Test
    void equalsCheck_withExpression_passes() throws Exception {
        byte[] docA = docxWithLines("Nombre de jours : 19", "Taux journalier : 3000");
        service.loadDocumentA(docA, "cra.docx");
        service.updateLogicYaml("""
            version: "1"
            name: "Test"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: taux
                type: amount
                source: from_a
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours * taux"
              - name: taux_tva
                type: number
                source: input
                default: "20"
              - name: montant_tva
                type: amount
                source: formula
                formula: "round(montant_ht * taux_tva / 100, 2)"
              - name: montant_ttc
                type: amount
                source: formula
                formula: "montant_ht + montant_tva"
            checks:
              - type: equals
                left: "montant_ht + montant_tva"
                right: "montant_ttc"
            """);
        service.updateCustomerYaml("""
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
        service.setExpectedValue("montant_ht", new BigDecimal("57000.00"));
        service.setExpectedValue("montant_tva", new BigDecimal("11400.00"));
        service.setExpectedValue("montant_ttc", new BigDecimal("68400.00"));

        TestReport report = service.runTest();

        assertThat(report.allPassed()).isTrue();
        // The equals check montant_ht + montant_tva == montant_ttc must pass
        assertThat(report.fields().stream().noneMatch(f -> f.error() != null && f.error().contains("≠"))).isTrue();
    }

    // ---- Point 4a: unknown field in formula → French error at save time ---------
    @Test
    void unknownFieldInFormula_throwsAtYamlSaveTime() {
        String badLogic = """
            version: "1"
            name: "Test"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: montant_ht
                type: amount
                source: formula
                formula: "jour * 3000"
            checks: []
            """;
        // "jour" is not a declared field (should be "jours")
        assertThatThrownBy(() -> service.updateLogicYaml(badLogic))
            .isInstanceOf(AtelierException.class)
            .hasMessageContaining("jour")
            .hasMessageContaining("montant_ht");
    }

    // ---- Blocker 2: expected values read from template alignment, not customer.yaml ----

    private static final String CRA_LOGIC_YAML = """
        version: "1"
        name: "CRA → Facture"
        fields:
          - name: client
            type: text
            source: from_a
          - name: mois
            type: text
            source: from_a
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
          - name: numero
            type: id
            source: sequence
            format: "FAC-{yyyy}-{seq:4}"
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
          - name: montant_en_lettres
            type: text
            source: formula
            formula: "words_fr(montant_ttc)"
        checks: []
        """;

    private static final String CRA_CUSTOMER_YAML = """
        version: "1"
        readers:
          - field: client
            label: "Client"
            where: same_line
            type: text
          - field: mois
            label: "Mois"
            where: same_line
            type: text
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

    // ---- Blocker 2 addition: multi-placeholder paragraph extraction --------

    @Test
    void extractExpectedFromTemplate_multiPlaceholder_extractsBoth() throws Exception {
        // "TVA ({{taux_tva}} %) : {{montant_tva}}" is one paragraph with two placeholders
        byte[] template = docxWithLines("TVA ({{taux_tva}} %) : {{montant_tva}}");
        byte[] filledB  = docxWithLines("TVA (20 %) : 11 400,00");

        Map<String, Object> result = AtelierService.extractExpectedFromTemplate(template, filledB);

        assertThat(result.get("taux_tva")).as("taux_tva extracted").isNotNull();
        assertThat(result.get("taux_tva").toString()).isEqualTo("20");
        assertThat(result.get("montant_tva")).as("montant_tva extracted").isNotNull();
        // "11 400,00" with any space variant — normalised comparison via valuesMatch, just check presence
        assertThat(result.get("montant_tva").toString()).contains("11");
    }

    @Test
    void runTest_correctCRA_withTemplateAndFilledB_allTenFieldsPass() throws Exception {
        byte[] docA = docxWithLines(
            "Client : Atlas Conseil SARL",
            "Mois : novembre 2026",
            "Nombre de jours : 19",
            "Taux journalier : 3000"
        );
        // Template: one paragraph combines taux_tva AND montant_tva (multi-placeholder)
        byte[] template = docxWithLines(
            "Client : {{client}}",
            "Mois : {{mois}}",
            "Nombre de jours : {{jours}}",
            "Taux : {{taux}}",
            "TVA ({{taux_tva}} %) : {{montant_tva}}",
            "Numero : {{numero}}",
            "Total HT : {{montant_ht}}",
            "Total TTC : {{montant_ttc}}",
            "En lettres : {{montant_en_lettres}}"
        );
        // Filled B — values match what the engine should compute for 19 × 3000, TVA 20%
        byte[] filledB = docxWithLines(
            "Client : Atlas Conseil SARL",
            "Mois : novembre 2026",
            "Nombre de jours : 19",
            "Taux : 3000",
            "TVA (20 %) : 11400.00",
            "Numero : FAC-2026-0001",
            "Total HT : 57000.00",
            "Total TTC : 68400.00",
            "En lettres : soixante-huit mille quatre cents dirhams"
        );

        service.loadDocumentA(docA, "cra.docx");
        service.loadDocumentB(template, "template.docx");
        service.loadDocumentBExpected(filledB, "b_filled.docx");
        service.updateLogicYaml(CRA_LOGIC_YAML);
        service.updateCustomerYaml(CRA_CUSTOMER_YAML);

        TestReport report = service.runTest();

        assertThat(report.allPassed()).as("allPassed").isTrue();
        assertThat(report.exportEnabled()).as("exportEnabled").isTrue();
        assertThat(report.fields()).as("no failing fields")
            .noneMatch(f -> !f.matched());
        // numero is sequence: format matched, not exact value
        assertThat(report.fieldResult("numero").matched()).isTrue();
    }

    @Test
    void runTest_wrongFormula_withTemplateB_montantHtFailsWithMessage() throws Exception {
        byte[] docA = docxWithLines(
            "Client : Atlas Conseil SARL",
            "Mois : novembre 2026",
            "Nombre de jours : 19",
            "Taux journalier : 3000"
        );
        byte[] template = docxWithLines(
            "Client : {{client}}",
            "Mois : {{mois}}",
            "Nombre de jours : {{jours}}",
            "Taux : {{taux}}",
            "TVA : {{taux_tva}}",
            "Numero : {{numero}}",
            "Total HT : {{montant_ht}}",
            "TVA montant : {{montant_tva}}",
            "Total TTC : {{montant_ttc}}",
            "En lettres : {{montant_en_lettres}}"
        );
        byte[] filledB = docxWithLines(
            "Client : Atlas Conseil SARL",
            "Mois : novembre 2026",
            "Nombre de jours : 19",
            "Taux : 3000",
            "TVA : 20",
            "Numero : FAC-2026-0001",
            "Total HT : 57000.00",   // correct expected (19 × 3000)
            "TVA montant : 11400.00",
            "Total TTC : 68400.00",
            "En lettres : soixante-huit mille quatre cents dirhams"
        );

        // Wrong formula: jours + taux instead of jours * taux (19+3000=3019, not 57000)
        String wrongLogic = CRA_LOGIC_YAML.replace(
            "formula: \"jours * taux\"",
            "formula: \"jours + taux\"");

        service.loadDocumentA(docA, "cra.docx");
        service.loadDocumentB(template, "template.docx");
        service.loadDocumentBExpected(filledB, "b_filled.docx");
        service.updateLogicYaml(wrongLogic);
        service.updateCustomerYaml(CRA_CUSTOMER_YAML);

        TestReport report = service.runTest();

        assertThat(report.allPassed()).as("allPassed must be false").isFalse();
        assertThat(report.exportEnabled()).as("export must be blocked").isFalse();
        FieldResult montant = report.fieldResult("montant_ht");
        assertThat(montant.matched()).isFalse();
        assertThat(montant.error()).contains("calculé");
        // 19 + 3000 = 3019; expected is 57000
        assertThat(montant.error()).containsAnyOf("3019", "3 019");
        assertThat(montant.error()).containsAnyOf("57000", "57 000");
    }

    // helpers
    private byte[] docxWithLines(String... lines) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
}
