package io.docflow.app.gen.pkg;

import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.pkg.*;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest
class PackageImportTest {

    @Autowired PackageStore packageStore;
    @Autowired SigningService signingService;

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

    // ---- 1. valid signed package → imported successfully --------------------

    @Test
    void importValidPackage_appearsInList() throws Exception {
        byte[] pkg = buildValidSignedPackage();

        String id = packageStore.importPackage(pkg);

        assertThat(id).isNotBlank();
        List<ImportedPackageInfo> list = packageStore.listPackages();
        assertThat(list.stream().anyMatch(p -> p.id().equals(id))).isTrue();
    }

    // ---- 2. package signed with wrong key → rejected -------------------------

    @Test
    void packageSignedWithWrongKey_importFails() throws Exception {
        // Build a package signed with a DIFFERENT key (not the app's signing key)
        java.security.KeyPair alien = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String alienPubBase64 = Base64.getEncoder().encodeToString(alien.getPublic().getEncoded());

        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        Map<String, Object> expected = Map.of("montant_ht", "57000.00");
        DfpkgContents contents = new DfpkgContents(LOGIC_YAML, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", expected)));

        byte[] pkg = DfpkgWriter.write(contents, "Test", "1.0.0", alien.getPrivate(), alienPubBase64);

        assertThatThrownBy(() -> packageStore.importPackage(pkg))
            .isInstanceOf(PackageVerificationException.class);
    }

    // ---- helpers ------------------------------------------------------------

    private byte[] buildValidSignedPackage() throws Exception {
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        Map<String, Object> expected = Map.of("montant_ht", "57000.00");
        DfpkgContents contents = new DfpkgContents(LOGIC_YAML, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", expected)));
        return DfpkgWriter.write(contents, "CRA → Facture", "1.0.0",
            signingService.privateKey(), signingService.publicKeyBase64());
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
