package io.docflow.core.gen.pkg;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class DfpkgRoundtripTest {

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

    // ---- 1. unsigned round-trip ---------------------------------------------

    @Test
    void writeAndRead_unsigned_contentsPreserved() throws Exception {
        DfpkgContents original = buildContents();
        byte[] pkg = DfpkgWriter.write(original, "Test Package", "1.0.0", null, null);

        DfpkgContents read = DfpkgReader.read(pkg, null);

        assertThat(read.logicYaml()).isEqualTo(original.logicYaml());
        assertThat(read.customerYaml()).isEqualTo(original.customerYaml());
        assertThat(read.examples()).hasSize(1);
        assertThat(read.examples().get(0).name()).isEqualTo("ex-01");
        assertThat(read.examples().get(0).docAExtension()).isEqualTo("docx");
        assertThat(read.examples().get(0).expectedValues()).containsEntry("montant_ht", "57000.00");
    }

    // ---- 2. signed round-trip -----------------------------------------------

    @Test
    void writeAndRead_signed_signatureVerified() throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String pubBase64 = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());

        DfpkgContents original = buildContents();
        byte[] pkg = DfpkgWriter.write(original, "Test", "1.0.0", kp.getPrivate(), pubBase64);

        // Verify with matching public key → should succeed
        DfpkgContents read = DfpkgReader.read(pkg, kp.getPublic());
        assertThat(read.logicYaml()).isEqualTo(original.logicYaml());
        assertThat(read.examples()).hasSize(1);
    }

    // ---- 3. wrong key → verification fails ----------------------------------

    @Test
    void wrongKey_signatureVerificationFails() throws Exception {
        KeyPair signingKey  = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        KeyPair verifyKey   = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String pubBase64 = Base64.getEncoder().encodeToString(signingKey.getPublic().getEncoded());

        DfpkgContents original = buildContents();
        byte[] pkg = DfpkgWriter.write(original, "Test", "1.0.0", signingKey.getPrivate(), pubBase64);

        assertThatThrownBy(() -> DfpkgReader.read(pkg, verifyKey.getPublic()))
            .isInstanceOf(PackageVerificationException.class)
            .hasMessageContaining("invalide");
    }

    // ---- 4. verifyExamples replays the engine -------------------------------

    @Test
    void verifyExamples_correctExpected_returnsEmptyFailures() throws Exception {
        DfpkgContents contents = buildContents(); // 19 * 3000 = 57000.00
        List<String> failures = DfpkgReader.verifyExamples(contents);
        assertThat(failures).isEmpty();
    }

    @Test
    void verifyExamples_wrongExpected_returnsFailure() throws Exception {
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        Map<String, Object> wrongExpected = Map.of("montant_ht", "99999.00"); // wrong
        ExamplePair ex = new ExamplePair("ex-01", docA, "docx", wrongExpected);
        DfpkgContents contents = new DfpkgContents(LOGIC_YAML, CUSTOMER_YAML, null, List.of(ex));

        List<String> failures = DfpkgReader.verifyExamples(contents);
        assertThat(failures).isNotEmpty();
        assertThat(failures.get(0)).contains("montant_ht");
    }

    // ---- helpers ------------------------------------------------------------

    private DfpkgContents buildContents() throws Exception {
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        Map<String, Object> expected = Map.of("montant_ht", "57000.00");
        return new DfpkgContents(LOGIC_YAML, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", expected)));
    }

    private byte[] buildDocx(String... lines) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
}
