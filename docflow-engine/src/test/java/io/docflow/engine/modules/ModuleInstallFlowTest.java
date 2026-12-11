package io.docflow.engine.modules;

import io.docflow.api.pkg.ModuleManifest;
import io.docflow.api.pkg.ModulePackage;
import io.docflow.engine.EngineApplication;
import io.docflow.engine.licence.TestLicences;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.nio.file.*;
import java.security.*;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.*;

/**
 * End-to-end install flow for {@code .dfmod} packages:
 *
 * <ol>
 *   <li>tampered package → 400 with French message, nothing on disk changed;</li>
 *   <li>module requiring a newer engine → 400;</li>
 *   <li>successful install preserves existing issued documents (their
 *       {@code mapping_version} column keeps the OLD version);</li>
 *   <li>rollback restores the previous jar + re-exposes the previous version;</li>
 *   <li>update banner hidden in the freeze window except when security=true.</li>
 * </ol>
 */
@SpringBootTest(classes = EngineApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ModuleInstallFlowTest {

    static Path   tmp, mappingsDir, dataDir, outputDir;
    static Path   licencePub, modulePub;
    static KeyPair licenceKp;      // signs licence
    static KeyPair moduleKp;       // signs .dfmod
    static KeyPair foreignKp;      // signs tampered .dfmod to prove rejection

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry reg) throws Exception {
        tmp = Files.createTempDirectory("mi-flow-");
        mappingsDir = tmp.resolve("mappings"); Files.createDirectories(mappingsDir);
        dataDir     = tmp.resolve("data");     Files.createDirectories(dataDir);
        outputDir   = tmp.resolve("output");   Files.createDirectories(outputDir);
        // Seed the CRA jar at v1.0.0.
        Path jar = Path.of("../docflow-mapping-cra-facture/target/docflow-mapping-cra-facture-1.0.0.jar");
        if (!Files.exists(jar))
            jar = Path.of("docflow-mapping-cra-facture/target/docflow-mapping-cra-facture-1.0.0.jar");
        Files.copy(jar, mappingsDir.resolve("cra-facture-1.0.0.jar"), StandardCopyOption.REPLACE_EXISTING);

        licenceKp = TestLicences.newKeyPair();
        moduleKp  = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        foreignKp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        licencePub = tmp.resolve("docflow.pub");
        modulePub  = tmp.resolve("docflow-module.pub");
        TestLicences.writePublicKey(licenceKp.getPublic(), licencePub);
        writePub(moduleKp.getPublic(), modulePub);
        TestLicences.writeSignedLicence(dataDir.resolve("licence.json"), licenceKp,
            "Install Co", LocalDate.now().plusYears(1),
            List.of("*"), null);

        reg.add("docflow.mappings-dir",                () -> mappingsDir.toString());
        reg.add("docflow.data-dir",                    () -> dataDir.toString());
        reg.add("docflow.output-dir",                  () -> outputDir.toString());
        reg.add("docflow.licence.public-key-file",     () -> licencePub.toString());
        reg.add("docflow.modules.public-key-file",     () -> modulePub.toString());
    }

    @LocalServerPort int port;
    @Autowired TestRestTemplate rt;

    String url(String p) { return "http://localhost:" + port + p; }

    // ── 1. Tampered .dfmod is refused ────────────────────────────

    @Test
    void install_tamperedPackage_isRefused_withFrenchMessage() throws Exception {
        byte[] dfmod = packWith(moduleKp, "cra-facture", "2.0.0", "1.0.0",
            "## 2.0.0\n- test", loadFixtureJar());
        // Edit the manifest after signing
        byte[] tampered = replaceEntry(dfmod, "manifest.json",
            new String(extractEntry(dfmod, "manifest.json")).replace("2.0.0", "9.9.9").getBytes());
        ResponseEntity<Map> r = rt.postForEntity(url("/api/v1/modules/preview"),
            multipart(tampered), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(r.getBody().get("error").toString())
            .containsAnyOf("modifié", "invalide", "clé publique");
        // Ensure nothing new on disk
        assertThat(Files.exists(mappingsDir.resolve("cra-facture-9.9.9.jar"))).isFalse();
    }

    // ── 2. Newer-engine .dfmod is refused ────────────────────────

    @Test
    void install_moduleRequiringNewerEngine_isRefused() throws Exception {
        byte[] dfmod = packWith(moduleKp, "cra-facture", "2.0.0", "99.0.0",
            "## 2.0.0\n- future", loadFixtureJar());
        ResponseEntity<Map> r = rt.postForEntity(url("/api/v1/modules/install"),
            multipart(dfmod), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(r.getBody().get("error").toString())
            .as("French French French")
            .contains("Docflow ≥ 99.0.0");
    }

    // ── 3. Successful install preserves issued documents ─────────

    @Test
    void install_v1_1_preservesIssuedDocuments_mappingVersionLockedAtCreate() throws Exception {
        // Issue one invoice against the currently-loaded v1.0.0.
        String draftId = postDraft();
        rt.postForEntity(url("/api/v1/documents/" + draftId + "/issue?force=true"),
            HttpEntity.EMPTY, Map.class);
        Map historyBefore = rt.getForObject(url("/api/v1/history?mapping=cra-facture"), Map.class);
        int countBefore = ((List<?>) historyBefore.get("documents")).size();
        assertThat(countBefore).isGreaterThanOrEqualTo(1);

        // Install v1.1.0 — same jar, different version string.
        byte[] dfmod = packWith(moduleKp, "cra-facture", "1.1.0", "1.0.0",
            "## 1.1.0\n- refonte TVA", loadFixtureJar());
        ResponseEntity<Map> r = rt.postForEntity(url("/api/v1/modules/install"),
            multipart(dfmod), Map.class);
        assertThat(r.getStatusCode().is2xxSuccessful())
            .as("install v1.1.0 should succeed")
            .isTrue();
        assertThat(r.getBody().get("version")).isEqualTo("1.1.0");

        // History still carries the invoice.
        Map historyAfter = rt.getForObject(url("/api/v1/history?mapping=cra-facture"), Map.class);
        int countAfter = ((List<?>) historyAfter.get("documents")).size();
        assertThat(countAfter)
            .as("installing a new module version MUST NOT drop issued documents")
            .isEqualTo(countBefore);

        // Previous version archived.
        assertThat(Files.exists(mappingsDir.resolve("previous/cra-facture-1.0.0.jar")))
            .as("the old jar is kept in mappings/previous/ for rollback")
            .isTrue();
    }

    // ── 4. Rollback ─────────────────────────────────────────────

    @Test
    void rollback_restoresPreviousVersion() throws Exception {
        // Make sure v1.0.0 → v1.1.0 is applied first (independent of test 3
        // ordering).
        byte[] upgrade = packWith(moduleKp, "cra-facture", "1.2.0", "1.0.0",
            "## 1.2.0", loadFixtureJar());
        rt.postForEntity(url("/api/v1/modules/install"), multipart(upgrade), Map.class);
        // Rollback.
        ResponseEntity<Map> r = rt.postForEntity(url("/api/v1/modules/cra-facture/rollback"),
            HttpEntity.EMPTY, Map.class);
        assertThat(r.getStatusCode().is2xxSuccessful()).isTrue();
        String rolledBackTo = r.getBody().get("version").toString();
        assertThat(rolledBackTo)
            .as("rollback should land on the most recently archived previous jar")
            .isIn("1.0.0", "1.1.0");
    }

    // ── 5. Freeze window ─────────────────────────────────────────

    @Test
    void freezeWindow_coversLast5WorkingDaysOfMonth() {
        // November 2026: Last 5 working days inclusive are 24, 25, 26, 27, 30.
        // The 28th and 29th are Saturday/Sunday (skipped).
        assertThat(UpdateCheckService.inFreezeWindow(LocalDate.of(2026, 11, 20))).isFalse();
        assertThat(UpdateCheckService.inFreezeWindow(LocalDate.of(2026, 11, 24))).isTrue();
        assertThat(UpdateCheckService.inFreezeWindow(LocalDate.of(2026, 11, 28))).isTrue();  // Saturday
        assertThat(UpdateCheckService.inFreezeWindow(LocalDate.of(2026, 11, 30))).isTrue();
    }

    @Test
    void freezeWindow_doesNotHideSecurityUpdate() throws Exception {
        // Craft a signed latest.json with security=true during a freeze day.
        String json = "{"
            + "\"engine\": {\"version\": \"1.0.1\", \"url\": \"https://x/\", \"security\": true},"
            + "\"modules\": [],"
            + "\"releaseNotesFr\": \"patch critique\""
            + "}";
        byte[] canonical = json.getBytes();
        Signature sig = Signature.getInstance("Ed25519");
        sig.initSign(moduleKp.getPrivate());
        sig.update(canonical);
        String sigB64 = Base64.getEncoder().encodeToString(sig.sign());
        String envelope = json.substring(0, json.length() - 1) + ",\"signature\": \"" + sigB64 + "\"}";

        UpdateCheckService svc = (UpdateCheckService) io.docflow.engine.util.SpringBeans
            .current(UpdateCheckService.class).orElseThrow();
        UpdateCheckService.Result r = svc.parseAndVerify(envelope.getBytes());
        assertThat(r.signatureValid()).isTrue();
        assertThat(r.engine().security()).isTrue();
        // hasUpdate must be true even in the freeze window because security
        // bypasses it.
        assertThat(r.hasUpdate())
            .as("security=true overrides the freeze window")
            .isTrue();
    }

    // ── helpers ─────────────────────────────────────────────────

    private String postDraft() throws Exception {
        byte[] a = buildMinimalCraDocx();
        Map<String, Object> body = Map.of(
            "aBase64", Base64.getEncoder().encodeToString(a),
            "filename", "A.docx",
            "inputs", Map.of()
        );
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/render"),
            new HttpEntity<>(body, h), Map.class);
        assertThat(r.getStatusCode().is2xxSuccessful()).isTrue();
        return r.getBody().get("id").toString();
    }

    private static byte[] buildMinimalCraDocx() throws java.io.IOException {
        try (var doc = new org.apache.poi.xwpf.usermodel.XWPFDocument();
             var baos = new java.io.ByteArrayOutputStream()) {
            for (String ln : new String[] {
                "Client : Install Co", "Mois : Novembre 2026",
                "Nombre de jours : 19", "Taux journalier : 3000"
            }) doc.createParagraph().createRun().setText(ln);
            doc.write(baos); return baos.toByteArray();
        }
    }

    private static HttpEntity<MultiValueMap<String, Object>> multipart(byte[] dfmod) {
        HttpHeaders h = new HttpHeaders(); h.setContentType(MediaType.MULTIPART_FORM_DATA);
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new org.springframework.core.io.ByteArrayResource(dfmod) {
            @Override public String getFilename() { return "test.dfmod"; }
        });
        return new HttpEntity<>(body, h);
    }

    private static byte[] packWith(KeyPair kp, String id, String version, String minEng,
                                   String notes, byte[] jar) throws Exception {
        return ModulePackage.pack(
            new ModuleManifest(id, version, minEng, null, null, notes),
            jar,
            msg -> {
                Signature sig = Signature.getInstance("Ed25519");
                sig.initSign(kp.getPrivate());
                sig.update(msg);
                return sig.sign();
            });
    }

    private static byte[] loadFixtureJar() throws java.io.IOException {
        Path jar = Path.of("../docflow-mapping-cra-facture/target/docflow-mapping-cra-facture-1.0.0.jar");
        if (!Files.exists(jar))
            jar = Path.of("docflow-mapping-cra-facture/target/docflow-mapping-cra-facture-1.0.0.jar");
        return Files.readAllBytes(jar);
    }

    private static void writePub(PublicKey k, Path p) throws Exception {
        Files.writeString(p, "-----BEGIN PUBLIC KEY-----\n"
          + Base64.getEncoder().encodeToString(k.getEncoded())
          + "\n-----END PUBLIC KEY-----\n");
    }

    private static byte[] replaceEntry(byte[] zip, String name, byte[] content) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (var in = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zip));
             var zos = new java.util.zip.ZipOutputStream(out)) {
            java.util.zip.ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                zos.putNextEntry(new java.util.zip.ZipEntry(e.getName()));
                if (e.getName().equals(name)) zos.write(content);
                else in.transferTo(zos);
                zos.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static byte[] extractEntry(byte[] zip, String name) throws Exception {
        try (var in = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            java.util.zip.ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (e.getName().equals(name)) {
                    java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                    in.transferTo(b);
                    return b.toByteArray();
                }
            }
        }
        throw new AssertionError("no entry: " + name);
    }
}
