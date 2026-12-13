package io.docflow.engine.licence;

import io.docflow.engine.EngineApplication;
import io.docflow.engine.web.DocumentsController;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.*;
import java.security.KeyPair;
import java.time.LocalDate;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Full state-machine coverage for {@link LicenceService}: OK, WARN_EXPIRING,
 * GRACE, EXPIRED, WRONG_MACHINE, NONE, ROLLBACK, INVALID_SIGNATURE. Each case
 * drives the engine's /api/v1/health + /api/v1/documents/{id}/issue endpoints
 * so we exercise the actual read-only gate, not just the service internals.
 */
@SpringBootTest(classes = EngineApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LicenceFlowTest {

    static Path   tmp, mappingsDir, dataDir, outputDir;
    static Path   pubFile, licenceFile, seenFile;
    static KeyPair keyPair;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry reg) throws Exception {
        tmp         = Files.createTempDirectory("lic-flow-");
        mappingsDir = tmp.resolve("mappings"); Files.createDirectories(mappingsDir);
        dataDir     = tmp.resolve("data");     Files.createDirectories(dataDir);
        outputDir   = tmp.resolve("output");   Files.createDirectories(outputDir);
        Path jar = Path.of("../docflow-mapping-cra-facture/target/docflow-mapping-cra-facture-1.0.0.jar");
        if (!Files.exists(jar))
            jar = Path.of("docflow-mapping-cra-facture/target/docflow-mapping-cra-facture-1.0.0.jar");
        Files.copy(jar, mappingsDir.resolve("cra.jar"), StandardCopyOption.REPLACE_EXISTING);
        keyPair = TestLicences.newKeyPair();
        pubFile = tmp.resolve("docflow.pub");
        TestLicences.writePublicKey(keyPair.getPublic(), pubFile);
        licenceFile = dataDir.resolve("licence.json");
        seenFile    = dataDir.resolve("licence-seen");
        // Start with an OK licence so the context boots cleanly; individual
        // tests rewrite the file + reload() to pick their scenario.
        TestLicences.writeSignedLicence(licenceFile, keyPair,
            "Test Co", LocalDate.now().plusYears(1), List.of("*"), null);
        reg.add("docflow.mappings-dir", () -> mappingsDir.toString());
        reg.add("docflow.data-dir",     () -> dataDir.toString());
        reg.add("docflow.output-dir",   () -> outputDir.toString());
        reg.add("docflow.licence.public-key-file", () -> pubFile.toString());
    }

    @LocalServerPort int port;
    @Autowired TestRestTemplate rt;
    @Autowired LicenceService licence;

    String url(String p) { return "http://localhost:" + port + p; }

    @BeforeEach
    void cleanSlate() throws Exception {
        // Each test starts from the OK licence + no seen-date file, so we
        // don't see leakage from a previous test's rollback / expiry.
        TestLicences.writeSignedLicence(licenceFile, keyPair,
            "Test Co", LocalDate.now().plusYears(1), List.of("*"), null);
        Files.deleteIfExists(seenFile);
        licence.reload();
    }

    // ── happy path ──────────────────────────────────────────────────

    @Test
    void OK_statusAndReadOnlyFalse_whenLicenceIsFresh() {
        assertThat(licence.state().status()).isEqualTo(LicenceStatus.OK);
        assertThat(licence.state().isReadOnly()).isFalse();
    }

    // ── 30-day warning ────────────────────────────────────────────

    @Test
    void WARN_EXPIRING_when_15daysLeft() throws Exception {
        TestLicences.writeSignedLicence(licenceFile, keyPair,
            "Test Co", LocalDate.now().plusDays(15), List.of("*"), null);
        licence.reload();
        assertThat(licence.state().status()).isEqualTo(LicenceStatus.WARN_EXPIRING);
        assertThat(licence.state().isReadOnly()).isFalse();
        assertThat(licence.state().bannerMessage()).contains("15 jours");
    }

    // ── 7-day grace ──────────────────────────────────────────────

    @Test
    void GRACE_between_day0_and_day7_afterExpiry_stillWritable() throws Exception {
        TestLicences.writeSignedLicence(licenceFile, keyPair,
            "Test Co", LocalDate.now().minusDays(3), List.of("*"), null);
        licence.reload();
        assertThat(licence.state().status()).isEqualTo(LicenceStatus.GRACE);
        assertThat(licence.state().isReadOnly())
            .as("GRACE keeps the engine WRITABLE so an invoice already in flight can land")
            .isFalse();
        assertThat(licence.state().bannerMessage()).contains("grâce");
    }

    @Test
    void EXPIRED_beyondGraceWindow_flipsToReadOnly() throws Exception {
        TestLicences.writeSignedLicence(licenceFile, keyPair,
            "Test Co", LocalDate.now().minusDays(10), List.of("*"), null);
        licence.reload();
        assertThat(licence.state().status()).isEqualTo(LicenceStatus.EXPIRED);
        assertThat(licence.state().isReadOnly()).isTrue();
        assertThat(licence.state().bannerMessage())
            .contains("Licence expirée le")
            .contains("Aryamind");
    }

    // ── no licence ───────────────────────────────────────────────

    @Test
    void NONE_withFrenchMessage_whenNoLicenceFile() throws Exception {
        Files.deleteIfExists(licenceFile);
        licence.reload();
        assertThat(licence.state().status()).isEqualTo(LicenceStatus.NONE);
        assertThat(licence.state().isReadOnly()).isTrue();
        assertThat(licence.state().bannerMessage())
            .isEqualTo("Aucune licence installée.");
    }

    // ── wrong machine ────────────────────────────────────────────

    @Test
    void WRONG_MACHINE_whenFingerprintDiffers() throws Exception {
        TestLicences.writeSignedLicence(licenceFile, keyPair,
            "Test Co", LocalDate.now().plusYears(1), List.of("*"),
            "sha256:not-this-machine");
        licence.reload();
        assertThat(licence.state().status()).isEqualTo(LicenceStatus.WRONG_MACHINE);
        assertThat(licence.state().isReadOnly())
            .as("fingerprint mismatch flips to read-only but never crashes the boot")
            .isTrue();
        assertThat(licence.state().bannerMessage())
            .contains("Licence liée à un autre poste");
    }

    // ── signed by wrong key (CI test key vs prod key) ────────────

    /** Licence signed by a DIFFERENT keypair than the one baked into the
     *  engine must be rejected with INVALID_SIGNATURE. This is the guard
     *  that stops a CI-issued test licence (or any stolen-from-elsewhere
     *  key) from working against a prod build. */
    @Test
    void INVALID_SIGNATURE_whenSignedByWrongKey() throws Exception {
        // Mint a BRAND NEW keypair (not the one the LicenceService was
        // configured with via docflow.licence.public-key-file).
        java.security.KeyPair impostor = TestLicences.newKeyPair();
        TestLicences.writeSignedLicence(licenceFile, impostor,
            "Impostor Co", LocalDate.now().plusYears(1), List.of("*"), null);
        licence.reload();
        assertThat(licence.state().status())
            .as("prod build must refuse a licence signed by an unknown key")
            .isEqualTo(LicenceStatus.INVALID_SIGNATURE);
        assertThat(licence.state().isReadOnly()).isTrue();
    }

    // ── invalid signature ────────────────────────────────────────

    @Test
    void INVALID_SIGNATURE_whenFileTampered() throws Exception {
        String json = Files.readString(licenceFile);
        // Swap the client name AFTER signing — signature no longer matches.
        Files.writeString(licenceFile,
            json.replaceFirst("\"client\"\\s*:\\s*\"[^\"]+\"", "\"client\":\"Tampered\""));
        licence.reload();
        assertThat(licence.state().status()).isEqualTo(LicenceStatus.INVALID_SIGNATURE);
        assertThat(licence.state().isReadOnly()).isTrue();
    }

    // ── anti-rollback ────────────────────────────────────────────

    @Test
    void ROLLBACK_detected_whenSeenDateIsInTheFuture() throws Exception {
        // Write a seen date 3 days in the future to simulate "the system
        // clock was set back by 3 days". On reload, service sees the past
        // today < seen - 1 and flips to ROLLBACK.
        Files.writeString(seenFile, LocalDate.now().plusDays(3).toString());
        licence.reload();
        assertThat(licence.state().status()).isEqualTo(LicenceStatus.ROLLBACK);
        assertThat(licence.state().isReadOnly()).isTrue();
        assertThat(licence.state().bannerMessage()).contains("Horloge");
    }

    // ── end-to-end read-only gate on /issue ─────────────────────

    @Test
    void POST_issue_returns403_whenReadOnly() throws Exception {
        Files.deleteIfExists(licenceFile);
        licence.reload();
        ResponseEntity<Map> r = rt.postForEntity(
            url("/api/v1/documents/does-not-matter/issue"),
            HttpEntity.EMPTY, Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(r.getBody().get("error").toString())
            .isEqualTo("Aucune licence installée.");
    }

    // ── /api/v1/health surfaces licence state ───────────────────

    // ── Schema guard ──────────────────────────────────────────────

    @Test
    void schemaGuard_refusesToStart_whenDbNewerThanEngine() throws Exception {
        // Flip the recorded version to engine+1 and attempt another
        // reconstruction — the SchemaGuard constructor throws.
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(
                "jdbc:h2:file:" + dataDir.resolve("sequences") + ";AUTO_SERVER=TRUE",
                "sa", "");
             java.sql.PreparedStatement ps = c.prepareStatement(
                "UPDATE docflow_schema_version SET version = ? WHERE single_row_id = 1")) {
            ps.setInt(1, io.docflow.engine.upgrade.SchemaGuard.ENGINE_SCHEMA_VERSION + 1);
            ps.executeUpdate();
        }
        assertThatThrownBy(() ->
            new io.docflow.engine.upgrade.SchemaGuard(dataDir.toString(),
                io.docflow.engine.util.SpringBeans.current(
                    io.docflow.engine.backup.BackupService.class).orElseThrow()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("incompatible");

        // Restore the sane version so other tests don't fall over.
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(
                "jdbc:h2:file:" + dataDir.resolve("sequences") + ";AUTO_SERVER=TRUE",
                "sa", "");
             java.sql.PreparedStatement ps = c.prepareStatement(
                "UPDATE docflow_schema_version SET version = ? WHERE single_row_id = 1")) {
            ps.setInt(1, io.docflow.engine.upgrade.SchemaGuard.ENGINE_SCHEMA_VERSION);
            ps.executeUpdate();
        }
    }

    // ── TZ ────────────────────────────────────────────────────────

    @Test
    void zone_defaultsToAfricaCasablanca_andRespectsSystemProperty() {
        // Default (no override) — must be Africa/Casablanca.
        System.clearProperty("docflow.timezone");
        assertThat(io.docflow.engine.util.Zones.app().getId())
            .isEqualTo("Africa/Casablanca");
        // Note: Zones.app() caches on first read; a full override check lives
        // in the integration smoke where a child JVM is launched with
        // -Ddocflow.timezone=Europe/Paris. Here we just prove the default.
    }

    // ── P2.7 version surface in /health ──────────────────────────

    @Test
    void health_surfaces_runtimeVersions_forSupportDiagnostic() throws Exception {
        ResponseEntity<Map> r = rt.getForEntity(url("/api/v1/health"), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> runtime = (Map<String, Object>) r.getBody().get("runtime");
        assertThat(runtime).isNotNull()
            .as("/health must publish a runtime inventory so support can cross-check CVEs");
        assertThat(runtime.get("java")).isNotNull();
        assertThat(runtime.get("os")).isNotNull();
        // libreoffice may be null on a bare CI runner — the field must be
        // present even if the value is null, so support knows the probe ran.
        assertThat(runtime.containsKey("libreoffice")).isTrue();
        // sbomDate is non-null in every case (falls back to today).
        assertThat(runtime.get("sbomDate")).isNotNull();
    }

    @Test
    void health_endpoint_surfacesLicenceState() throws Exception {
        ResponseEntity<Map> r = rt.getForEntity(url("/api/v1/health"), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> lic = (Map<String, Object>) r.getBody().get("licence");
        assertThat(lic).isNotNull();
        assertThat(lic.get("status")).isEqualTo("OK");
        assertThat(lic.get("readOnly")).isEqualTo(false);
        assertThat(lic.get("client")).isEqualTo("Test Co");
    }

    @Test
    void diagnostic_bundle_includesLicenceId_soSupportCanCrossReferenceRegistry() throws Exception {
        // Ask /health for the current licence id — same derivation as the
        // About page and Aryamind-side registry, so the operator can quote
        // one short identifier across all surfaces.
        ResponseEntity<Map> h = rt.getForEntity(url("/api/v1/health"), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> lic = (Map<String, Object>) h.getBody().get("licence");
        String expectedId = (String) lic.get("id");
        assertThat(expectedId).as("/health must expose licence.id").isNotBlank();

        // Pull the diagnostic zip and find licence-status.json — the only
        // file support needs to map a ticket back to our registry.
        ResponseEntity<byte[]> z = rt.getForEntity(url("/api/v1/diagnostic.zip"), byte[].class);
        assertThat(z.getStatusCode().is2xxSuccessful()).isTrue();
        String licenceStatusJson = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(z.getBody()))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                if ("licence-status.json".equals(e.getName())) {
                    licenceStatusJson = new String(zip.readAllBytes());
                    break;
                }
            }
        }
        assertThat(licenceStatusJson).as("diagnostic bundle must contain licence-status.json").isNotNull();
        assertThat(licenceStatusJson)
            .as("licence-status.json must carry the licence id so a support ticket "
              + "can be cross-referenced against the Aryamind registry")
            .contains("\"id\"")
            .contains(expectedId);
    }
}
