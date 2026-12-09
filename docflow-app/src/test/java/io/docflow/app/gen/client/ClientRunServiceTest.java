package io.docflow.app.gen.client;

import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.pkg.*;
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

class ClientRunServiceTest {

    @TempDir Path tempDir;

    PackageStore packageStore;
    ClientRunService runService;
    String packageId;

    private static final String LOGIC_YAML = """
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

    private static final String CUSTOMER_YAML = """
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

    @BeforeEach
    void setUp() throws Exception {
        SigningService signing = new SigningService(tempDir.toString());
        packageStore = new PackageStore(tempDir.toString(), signing);
        runService   = new ClientRunService(tempDir.toString(), packageStore);

        // Build and import a minimal valid package
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        Map<String, Object> expected = Map.of("montant_ht", "57000.00");
        DfpkgContents contents = new DfpkgContents(LOGIC_YAML, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", expected)));
        byte[] pkg = DfpkgWriter.write(contents, "CRA → Facture", "1.0.0",
            signing.privateKey(), signing.publicKeyBase64());
        packageId = packageStore.importPackage(pkg);
    }

    // ---- 1. generate with manual inputs computes correctly ------------------

    @Test
    void generate_withManualInputs_computesCorrectValues() throws Exception {
        Map<String, String> inputs = Map.of("jours", "19", "taux", "3000.00");
        ClientRunResult result = runService.generate(packageId, inputs);

        assertThat(result.allPassed()).isTrue();
        assertThat(result.errors()).isEmpty();
        assertThat(result.computedValues()).containsKey("montant_ht");
        assertThat(result.computedValues().get("montant_ht")).isEqualTo("57 000,00");
    }

    // ---- 2. sequence increments on each renderAndAllocate call ----------------------

    @Test
    void renderAndAllocate_sequenceIncrements_afterSuccessfulRun() throws Exception {
        Map<String, String> inputs = Map.of("jours", "19", "taux", "3000.00");

        RenderResult r1 = runService.renderAndAllocate(packageId, inputs);
        RenderResult r2 = runService.renderAndAllocate(packageId, inputs);

        assertThat(r1.sequence()).isGreaterThan(0);
        assertThat(r2.sequence()).isEqualTo(r1.sequence() + 1);
    }

    // ---- 3. history contains completed runs (via renderAndAllocate) ----------

    @Test
    void renderAndAllocate_successfulRun_appearsInHistory() throws Exception {
        Map<String, String> inputs = Map.of("jours", "10", "taux", "3000.00");

        runService.renderAndAllocate(packageId, inputs);

        List<RunSummary> history = runService.getHistory(packageId);
        assertThat(history).isNotEmpty();
        assertThat(history.get(0).allPassed()).isTrue();
        assertThat(history.get(0).sequence()).isGreaterThan(0);
    }

    // ---- 4. prepareFields returns from_a and input fields -------------------

    @Test
    void prepareFields_returnsNonFormulaFields_withLabels() throws Exception {
        List<FieldInfo> fields = runService.prepareFields(packageId);

        assertThat(fields).hasSize(2); // jours + taux (montant_ht is formula)
        assertThat(fields.stream().map(FieldInfo::name)).containsExactlyInAnyOrder("jours", "taux");
        assertThat(fields.stream().filter(f -> f.name().equals("jours"))
            .map(FieldInfo::label).findFirst()).hasValue("Nombre de jours");
    }

    // ---- 5. sequence source: auto-formatted ID, never duplicated ----------------

    @Test
    void generate_sequenceSource_allocatesFormattedId() throws Exception {
        SigningService signing2 = new SigningService(tempDir.toString());
        PackageStore store2    = new PackageStore(tempDir.toString(), signing2);
        ClientRunService svc2  = new ClientRunService(tempDir.toString(), store2);

        String seqLogic = """
            version: "1"
            name: "Seq Test"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: taux
                type: amount
                source: from_a
              - name: numero_facture
                type: id
                source: sequence
                format: "FAC-{yyyy}-{seq:4}"
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours * taux"
            checks: []
            """;

        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        Map<String, Object> expected = Map.of("montant_ht", "57000.00");
        DfpkgContents contents = new DfpkgContents(seqLogic, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", expected)));
        byte[] pkg = DfpkgWriter.write(contents, "Seq", "1.0.0",
            signing2.privateKey(), signing2.publicKeyBase64());
        String seqPkgId = store2.importPackage(pkg);

        Map<String, String> inputs = Map.of("jours", "19", "taux", "3000.00");
        // generate() shows preview — both calls show same preview seq (not committed)
        ClientRunResult preview = svc2.generate(seqPkgId, inputs);
        assertThat(preview.allPassed()).isTrue();
        String previewNum = preview.computedValues().get("numero_facture");
        assertThat(previewNum).as("sequence field must be set in preview").isNotBlank();
        assertThat(previewNum).matches("FAC-\\d{4}-\\d{4}");

        // renderAndAllocate commits unique sequences
        RenderResult ra1 = svc2.renderAndAllocate(seqPkgId, inputs);
        RenderResult ra2 = svc2.renderAndAllocate(seqPkgId, inputs);
        assertThat(ra1.sequence()).isGreaterThan(0);
        assertThat(ra2.sequence()).isGreaterThan(ra1.sequence());
        assertThat(svc2.getHistory(seqPkgId)).hasSize(2);
    }

    // ---- Point 2: generate does not write history; renderAndAllocate does ------

    @Test
    void generate_doesNotWriteHistory_sequenceNotCommitted() throws Exception {
        Map<String, String> inputs = Map.of("jours", "19", "taux", "3000.00");
        // Call generate 10 times
        for (int i = 0; i < 10; i++) {
            runService.generate(packageId, inputs);
        }
        assertThat(runService.getHistory(packageId)).isEmpty();
    }

    @Test
    void renderAndAllocate_twoDownloads_produceTwoDifferentSequences() throws Exception {
        SigningService signing2 = new SigningService(tempDir.toString());
        PackageStore store2 = new PackageStore(tempDir.toString(), signing2);
        ClientRunService svc2 = new ClientRunService(tempDir.toString(), store2);

        String seqLogic = """
            version: "1"
            name: "Seq Download Test"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: taux
                type: amount
                source: from_a
              - name: numero
                type: id
                source: sequence
                format: "FAC-{yyyy}-{seq:4}"
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours * taux"
            checks: []
            """;
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        Map<String, Object> expected = Map.of("montant_ht", "57000.00");
        DfpkgContents contents = new DfpkgContents(seqLogic, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", expected)));
        byte[] pkg = DfpkgWriter.write(contents, "SeqDl", "1.0.0",
            signing2.privateKey(), signing2.publicKeyBase64());
        String seqPkgId = store2.importPackage(pkg);

        Map<String, String> inputs = Map.of("jours", "19", "taux", "3000.00");

        // 10 generate calls → 0 history rows
        for (int i = 0; i < 10; i++) svc2.generate(seqPkgId, inputs);
        assertThat(svc2.getHistory(seqPkgId)).isEmpty();

        // 2 downloads → 2 history rows with different sequence numbers
        RenderResult r1 = svc2.renderAndAllocate(seqPkgId, inputs);
        RenderResult r2 = svc2.renderAndAllocate(seqPkgId, inputs);

        assertThat(svc2.getHistory(seqPkgId)).hasSize(2);
        assertThat(r1.sequence()).isNotEqualTo(r2.sequence());
        assertThat(r1.sequence()).isGreaterThan(0);
        assertThat(r2.sequence()).isGreaterThan(r1.sequence());
    }

    // ---- Blocker 1: formatted display values must not corrupt the engine ---------

    @Test
    void generate_withVariousFrMAFormats_allParsed() throws Exception {
        // All these taux strings represent 3000.00 in various locales/display formats.
        // After extract() the UI shows "3 000,00" (fr-MA with U+202F); when that value
        // is sent back to generate(), the engine must not reject it.
        for (String taux : List.of(
                "3 000,00",   // narrow no-break space + comma (output of formatAmount)
                "3 000,00",   // non-breaking space + comma
                "3 000,00",        // regular space + comma
                "3000",            // plain integer
                "3000.00",         // canonical dot decimal
                "3,000.00")) {     // US thousands comma + dot decimal
            Map<String, String> inputs = Map.of("jours", "19", "taux", taux);
            ClientRunResult result = runService.generate(packageId, inputs);

            assertThat(result.errors()).as("errors for taux='%s'".formatted(taux)).isEmpty();
            String raw = result.computedValues().get("montant_ht")
                .replaceAll("[\\u202F\\u00A0\\s]", "").replace(",", ".");
            assertThat(new BigDecimal(raw))
                .as("montant_ht for taux='%s'".formatted(taux))
                .isEqualByComparingTo("57000.00");
        }
    }

    // ---- Point 2: before doc drop (no FROM_A keys) → no errors shown ---------

    @Test
    void generate_beforeDocDrop_noFromAKeys_showsNoErrors() throws Exception {
        // FROM_A keys absent → doc not yet dropped → nothing shown in red
        Map<String, String> inputs = Map.of();
        ClientRunResult result = runService.generate(packageId, inputs);

        assertThat(result.errors()).as("no errors before doc drop").isEmpty();
        assertThat(result.allPassed()).isFalse();
    }

    // ---- Point 2: extract() returns blank for FROM_A fields not found in doc -

    @Test
    void extract_docWithoutFromAField_returnsBlankForMissingField() throws Exception {
        byte[] docSansJours = buildDocx("Taux journalier : 3000"); // only taux, no jours
        Map<String, String> extracted = runService.extract(packageId, docSansJours, "docx");

        // "jours" key must be present (blank) so UI knows doc was dropped but field not found
        assertThat(extracted).containsKey("jours");
        assertThat(extracted.get("jours")).isBlank();
        assertThat(extracted.get("taux")).isNotBlank();
    }

    // ---- Point 3: renderAndAllocate returns formatted sequence IDs in computedValues ---

    @Test
    void renderAndAllocate_computedValues_containsFormattedSequenceId() throws Exception {
        SigningService signing2 = new SigningService(tempDir.toString());
        PackageStore store2 = new PackageStore(tempDir.toString(), signing2);
        ClientRunService svc2 = new ClientRunService(tempDir.toString(), store2);

        String seqLogic = """
            version: "1"
            name: "Invoice Seq"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: taux
                type: amount
                source: from_a
              - name: numero
                type: id
                source: sequence
                format: "FAC-{yyyy}-{seq:4}"
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours * taux"
            checks: []
            """;
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        Map<String, Object> expected = Map.of("montant_ht", "57000.00");
        DfpkgContents contents = new DfpkgContents(seqLogic, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", expected)));
        byte[] pkg = DfpkgWriter.write(contents, "Invoice", "1.0.0",
            signing2.privateKey(), signing2.publicKeyBase64());
        String seqPkgId = store2.importPackage(pkg);

        Map<String, String> inputs = Map.of("jours", "19", "taux", "3000.00");
        RenderResult r1 = svc2.renderAndAllocate(seqPkgId, inputs);
        RenderResult r2 = svc2.renderAndAllocate(seqPkgId, inputs);

        int year = java.time.LocalDate.now().getYear();
        assertThat(r1.computedValues().get("numero"))
            .as("first render sequence ID")
            .isEqualTo("FAC-" + year + "-0001");
        assertThat(r2.computedValues().get("numero"))
            .as("second render sequence ID")
            .isEqualTo("FAC-" + year + "-0002");
        assertThat(svc2.getHistory(seqPkgId)).hasSize(2);
    }

    // ---- P1: generate returns pending=true before any doc is dropped ---------

    @Test
    void generate_beforeDocDrop_returnsPendingTrue() throws Exception {
        Map<String, String> inputs = Map.of(); // no FROM_A keys
        ClientRunResult result = runService.generate(packageId, inputs);

        assertThat(result.pending()).as("pending=true before drop").isTrue();
        assertThat(result.errors()).isEmpty();
    }

    // ---- P1: generate includes previewFields for sequence fields --------------

    @Test
    void generate_sequenceField_appearsInPreviewFields() throws Exception {
        SigningService signing2 = new SigningService(tempDir.toString());
        PackageStore store2 = new PackageStore(tempDir.toString(), signing2);
        ClientRunService svc2 = new ClientRunService(tempDir.toString(), store2);

        String seqLogic = """
            version: "1"
            name: "Preview Seq"
            fields:
              - name: jours
                type: number
                source: from_a
              - name: taux
                type: amount
                source: from_a
              - name: numero_fac
                type: id
                source: sequence
                format: "FAC-{yyyy}-{seq:4}"
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours * taux"
            checks: []
            """;
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        DfpkgContents contents = new DfpkgContents(seqLogic, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", Map.of("montant_ht", "57000.00"))));
        byte[] pkg = DfpkgWriter.write(contents, "Preview Seq", "1.0.0",
            signing2.privateKey(), signing2.publicKeyBase64());
        String seqPkgId = store2.importPackage(pkg);

        Map<String, String> inputs = Map.of("jours", "19", "taux", "3000.00");
        ClientRunResult result = svc2.generate(seqPkgId, inputs);

        assertThat(result.previewFields())
            .as("sequence field listed as preview")
            .contains("numero_fac");
        assertThat(result.computedValues().get("numero_fac"))
            .as("preview value formatted")
            .matches("FAC-\\d{4}-\\d{4}");
    }

    // ---- P4: logic.yaml label: takes precedence over customer.yaml label ------

    @Test
    void prepareFields_logicYamlLabel_precedesReaderLabel() throws Exception {
        SigningService signing2 = new SigningService(tempDir.toString());
        PackageStore store2 = new PackageStore(tempDir.toString(), signing2);
        ClientRunService svc2 = new ClientRunService(tempDir.toString(), store2);

        // logic.yaml has label: for jours; customer.yaml reader also has a label for jours
        String logicWithLabel = """
            version: "1"
            name: "Label Test"
            fields:
              - name: jours
                type: number
                source: from_a
                label: "Nombre de jours travaillés"
              - name: taux
                type: amount
                source: from_a
              - name: montant_ht
                type: amount
                source: formula
                formula: "jours * taux"
            checks: []
            """;
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        DfpkgContents contents = new DfpkgContents(logicWithLabel, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", Map.of("montant_ht", "57000.00"))));
        byte[] pkg = DfpkgWriter.write(contents, "Label Test", "1.0.0",
            signing2.privateKey(), signing2.publicKeyBase64());
        String pkgId = store2.importPackage(pkg);

        List<FieldInfo> fields = svc2.prepareFields(pkgId);
        FieldInfo joursField = fields.stream().filter(f -> f.name().equals("jours")).findFirst().orElseThrow();

        // logic.yaml label "Nombre de jours travaillés" must win over customer.yaml "Nombre de jours"
        assertThat(joursField.label()).isEqualTo("Nombre de jours travaillés");
    }

    // ---- Blocker 1: missing FROM_A field → user-friendly error ----------------

    @Test
    void generate_missingFromAField_returnsIntrouvableError() throws Exception {
        // "jours" key present but blank — simulates extract() finding field absent in doc A
        Map<String, String> inputs = Map.of("jours", "", "taux", "3000.00");
        ClientRunResult result = runService.generate(packageId, inputs);

        assertThat(result.allPassed()).isFalse();
        assertThat(result.errors())
            .anyMatch(e -> e.getOrDefault("message", "").contains("introuvable dans le document A"));
        // The reader label "Nombre de jours" must appear in the message
        assertThat(result.errors())
            .anyMatch(e -> e.getOrDefault("message", "").contains("Nombre de jours"));
    }

    // helpers
    private byte[] buildDocx(String... lines) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
}
