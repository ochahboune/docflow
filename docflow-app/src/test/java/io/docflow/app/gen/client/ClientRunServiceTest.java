package io.docflow.app.gen.client;

import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.pkg.*;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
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

    // ---- 2. sequence increments on each successful run ----------------------

    @Test
    void generate_sequenceIncrements_afterSuccessfulRun() throws Exception {
        Map<String, String> inputs = Map.of("jours", "19", "taux", "3000.00");

        ClientRunResult r1 = runService.generate(packageId, inputs);
        ClientRunResult r2 = runService.generate(packageId, inputs);

        assertThat(r1.allPassed()).isTrue();
        assertThat(r2.allPassed()).isTrue();
        assertThat(r2.sequence()).isEqualTo(r1.sequence() + 1);
    }

    // ---- 3. history contains completed runs ---------------------------------

    @Test
    void generate_successfulRun_appearsInHistory() throws Exception {
        Map<String, String> inputs = Map.of("jours", "10", "taux", "3000.00");

        runService.generate(packageId, inputs);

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
        ClientRunResult r1 = svc2.generate(seqPkgId, inputs);
        ClientRunResult r2 = svc2.generate(seqPkgId, inputs);

        assertThat(r1.allPassed()).isTrue();
        assertThat(r2.allPassed()).isTrue();

        String n1 = r1.computedValues().get("numero_facture");
        String n2 = r2.computedValues().get("numero_facture");
        assertThat(n1).as("sequence field must be set").isNotBlank();
        assertThat(n2).as("second run must get different number").isNotEqualTo(n1);
        assertThat(n1).matches("FAC-\\d{4}-\\d{4}");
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
