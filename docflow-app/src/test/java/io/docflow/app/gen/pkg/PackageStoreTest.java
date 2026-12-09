package io.docflow.app.gen.pkg;

import io.docflow.app.gen.client.ClientRunService;
import io.docflow.app.gen.client.RunSummary;
import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.pkg.*;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class PackageStoreTest {

    @TempDir Path tempDir;

    SigningService signing;
    PackageStore packageStore;

    private static final String LOGIC_V1 = """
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

    private static final String LOGIC_V2 = """
        version: "1"
        name: "CRA → Facture"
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
        signing = new SigningService(tempDir.toString());
        packageStore = new PackageStore(tempDir.toString(), signing);
    }

    // ---- P3: re-import of same name → same packageId (no duplicate) -----------

    @Test
    void importPackage_sameNameTwice_returnsSameId() throws Exception {
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");

        // v1 import
        DfpkgContents c1 = new DfpkgContents(LOGIC_V1, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", Map.of("montant_ht", "57000.00"))));
        byte[] pkg1 = DfpkgWriter.write(c1, "CRA → Facture", "1.0.0",
            signing.privateKey(), signing.publicKeyBase64());
        String id1 = packageStore.importPackage(pkg1);

        // v2 import — same name, different logic
        DfpkgContents c2 = new DfpkgContents(LOGIC_V2, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", Map.of("montant_ht", "57000.00"))));
        byte[] pkg2 = DfpkgWriter.write(c2, "CRA → Facture", "2.0.0",
            signing.privateKey(), signing.publicKeyBase64());
        String id2 = packageStore.importPackage(pkg2);

        assertThat(id2).isEqualTo(id1);  // same slot
        assertThat(packageStore.listPackages()).hasSize(1); // no duplicate in list
    }

    // ---- P3: previous version stored for rollback ----------------------------

    @Test
    void importPackage_sameNameTwice_previousVersionStoredForRollback() throws Exception {
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");

        DfpkgContents c1 = new DfpkgContents(LOGIC_V1, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", Map.of("montant_ht", "57000.00"))));
        byte[] pkg1 = DfpkgWriter.write(c1, "CRA → Facture", "1.0.0",
            signing.privateKey(), signing.publicKeyBase64());
        String id1 = packageStore.importPackage(pkg1);

        DfpkgContents c2 = new DfpkgContents(LOGIC_V2, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", Map.of("montant_ht", "57000.00"))));
        byte[] pkg2 = DfpkgWriter.write(c2, "CRA → Facture", "2.0.0",
            signing.privateKey(), signing.publicKeyBase64());
        packageStore.importPackage(pkg2);

        // Previous version must be accessible
        DfpkgContents prev = packageStore.loadPreviousPackage(id1);
        assertThat(prev).isNotNull();
        // The previous version had no taux_tva field
        assertThat(prev.logicYaml()).doesNotContain("taux_tva");
    }

    // ---- P3: history survives re-import of same name -------------------------

    @Test
    void importPackage_sameNameTwice_historyPreserved() throws Exception {
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");

        DfpkgContents c1 = new DfpkgContents(LOGIC_V1, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", Map.of("montant_ht", "57000.00"))));
        byte[] pkg1 = DfpkgWriter.write(c1, "CRA → Facture", "1.0.0",
            signing.privateKey(), signing.publicKeyBase64());
        String id1 = packageStore.importPackage(pkg1);

        // Run once to build history
        ClientRunService runSvc = new ClientRunService(tempDir.toString(), packageStore);
        runSvc.renderAndAllocate(id1, Map.of("jours", "19", "taux", "3000.00"));
        assertThat(runSvc.getHistory(id1)).hasSize(1);

        // Re-import with same name
        DfpkgContents c2 = new DfpkgContents(LOGIC_V2, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", Map.of("montant_ht", "57000.00"))));
        byte[] pkg2 = DfpkgWriter.write(c2, "CRA → Facture", "2.0.0",
            signing.privateKey(), signing.publicKeyBase64());
        String id2 = packageStore.importPackage(pkg2);

        // History must still be there under the same ID
        List<RunSummary> history = runSvc.getHistory(id2);
        assertThat(history).hasSize(1);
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
