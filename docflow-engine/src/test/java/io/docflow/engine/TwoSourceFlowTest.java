package io.docflow.engine;

import io.docflow.engine.seq.H2SequenceStore;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Multi-source regression. Loads the {@code docflow-mapping-two-source-test}
 * module (declares two required roles — {@code pv} + {@code contrat}) and
 * verifies the full flow: both sources flow to {@code read(Sources)},
 * the DOCX renders with values pulled from both, draft → issue → cancel
 * round-trips without losing either source.
 */
@SpringBootTest(classes = EngineApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TwoSourceFlowTest {

    static Path tmp, mappingsDir, dataDir, outputDir;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry reg) throws Exception {
        tmp = Files.createTempDirectory("two-src-");
        mappingsDir = tmp.resolve("mappings"); Files.createDirectories(mappingsDir);
        dataDir     = tmp.resolve("data");     Files.createDirectories(dataDir);
        outputDir   = tmp.resolve("output");   Files.createDirectories(outputDir);
        Path jar = Path.of("../docflow-mapping-two-source-test/target/docflow-mapping-two-source-test-1.0.0.jar");
        if (!Files.exists(jar))
            jar = Path.of("docflow-mapping-two-source-test/target/docflow-mapping-two-source-test-1.0.0.jar");
        assertThat(jar).as("two-source test jar — run `mvn install` at the repo root first").exists();
        Files.copy(jar, mappingsDir.resolve("two.jar"), StandardCopyOption.REPLACE_EXISTING);
        java.security.KeyPair kp = io.docflow.engine.licence.TestLicences.newKeyPair();
        Path pub = tmp.resolve("docflow.pub");
        io.docflow.engine.licence.TestLicences.writePublicKey(kp.getPublic(), pub);
        io.docflow.engine.licence.TestLicences.writeSignedLicence(
            dataDir.resolve("licence.json"), kp,
            "Test Co", java.time.LocalDate.now().plusYears(1),
            java.util.List.of("*"), null);
        reg.add("docflow.mappings-dir", () -> mappingsDir.toString());
        reg.add("docflow.data-dir",     () -> dataDir.toString());
        reg.add("docflow.output-dir",   () -> outputDir.toString());
        reg.add("docflow.licence.public-key-file", () -> pub.toString());
    }

    @LocalServerPort int port;
    @Autowired TestRestTemplate rt;
    @Autowired H2SequenceStore sequences;

    String url(String p) { return "http://localhost:" + port + p; }

    // ── draft ────────────────────────────────────────────────────────

    @Test
    void draft_requires_both_sources_and_readsFromEach() throws Exception {
        byte[] pv      = buildDocx("Consultant : Jane Doe", "Jours : 17");
        byte[] contrat = buildDocx("Client : Acme Corp",     "Taux journalier : 1500");

        ResponseEntity<Map> r = rt.postForEntity(
            url("/mapping/two-source/render"),
            multiSourceBody(Map.of("pv", pv, "contrat", contrat), Map.of()),
            Map.class);

        assertThat(r.getStatusCode().is2xxSuccessful())
            .as("draft creation returns 2xx with both sources")
            .isTrue();
        Map<String, Object> body = r.getBody();
        assertThat(body.get("status")).isEqualTo("BROUILLON");
        Map target = (Map) body.get("target");
        assertThat(target.get("consultant")).as("from PV slot").isEqualTo("Jane Doe");
        assertThat(target.get("client")).as("from contract slot").isEqualTo("Acme Corp");
        assertThat(target.get("jours").toString()).isEqualTo("17");
        // montant_ht computed from PV jours × contract taux
        String ht = target.get("montant_ht").toString().replaceAll("[\\u00A0\\u202F\\s]", " ");
        assertThat(ht).contains("25 500");
    }

    @Test
    void issue_thenCancel_roundTrip_preservesBothSources() throws Exception {
        byte[] pv      = buildDocx("Consultant : Mark Rider", "Jours : 10");
        byte[] contrat = buildDocx("Client : BetaCorp",        "Taux journalier : 2000");

        // Draft
        String id = rt.postForEntity(url("/mapping/two-source/render"),
            multiSourceBody(Map.of("pv", pv, "contrat", contrat), Map.of()),
            Map.class).getBody().get("id").toString();
        // Issue
        ResponseEntity<Map> iss = rt.postForEntity(
            url("/api/v1/documents/" + id + "/issue?force=true"), HttpEntity.EMPTY, Map.class);
        assertThat(iss.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(iss.getBody().get("numero").toString()).matches("TS-\\d{4}-\\d{3}");

        // Cancel — avoir rehydrates BOTH sources from sources_json.
        ResponseEntity<Map> av = rt.postForEntity(
            url("/api/v1/documents/" + id + "/cancel"), HttpEntity.EMPTY, Map.class);
        assertThat(av.getStatusCode().is2xxSuccessful())
            .as("cancel succeeds — proves sources_json was persisted + rehydrated")
            .isTrue();
        assertThat(av.getBody().get("numero").toString()).matches("AV-\\d{4}-\\d{3}");
        // The invoice is now ANNULEE and both docs appear in history for 2-source
        Map history = rt.getForObject(url("/api/v1/history?mapping=two-source"), Map.class);
        List docs = (List) history.get("documents");
        assertThat(docs).hasSizeGreaterThanOrEqualTo(2);
    }

    // ── field-error slot labels ─────────────────────────────────────

    @Test
    void preview_namesTheSlot_whenAFieldIsMissing() throws Exception {
        // PV missing the "Consultant" line → error should name PV.
        // Contract missing the "Client" line → error should name Contrat.
        byte[] pv      = buildDocx("Jours : 5");  // no "Consultant"
        byte[] contrat = buildDocx("Taux journalier : 1000"); // no "Client"
        ResponseEntity<Map> r = rt.postForEntity(
            url("/mapping/two-source/preview"),
            multiSourceBody(Map.of("pv", pv, "contrat", contrat), Map.of()),
            Map.class);
        assertThat(r.getStatusCode().is2xxSuccessful()).isTrue();
        @SuppressWarnings("unchecked")
        Map<String, String> errs = (Map<String, String>) r.getBody().get("fieldErrors");
        assertThat(errs.get("consultant"))
            .as("missing-value message names the PV slot")
            .contains("PV");
        assertThat(errs.get("client"))
            .as("missing-value message names the Contrat slot")
            .contains("Contrat");
    }

    // ── cross-source check: PV vs contract consultant must match ───

    @Test
    void crossSourceCheck_fires_whenConsultantsDisagree() throws Exception {
        byte[] pv      = buildDocx("Consultant : Jane Doe",  "Jours : 10");
        byte[] contrat = buildDocx("Consultant : John Roe",  "Client : X", "Taux journalier : 1000");
        ResponseEntity<Map> r = rt.postForEntity(
            url("/mapping/two-source/preview"),
            multiSourceBody(Map.of("pv", pv, "contrat", contrat), Map.of()),
            Map.class);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> checks = (List<Map<String, Object>>) r.getBody().get("checks");
        Map<String, Object> consultantCheck = checks.stream()
            .filter(c -> c.get("name").toString().contains("Consultant cohérent"))
            .findFirst().orElseThrow();
        assertThat(consultantCheck.get("passed"))
            .as("cross-source check must FAIL when PV and contract disagree")
            .isEqualTo(false);
    }

    @Test
    void crossSourceCheck_passes_whenConsultantsMatch() throws Exception {
        byte[] pv      = buildDocx("Consultant : Jane Doe",  "Jours : 10");
        byte[] contrat = buildDocx("Consultant : Jane Doe",  "Client : X", "Taux journalier : 1000");
        ResponseEntity<Map> r = rt.postForEntity(
            url("/mapping/two-source/preview"),
            multiSourceBody(Map.of("pv", pv, "contrat", contrat), Map.of()),
            Map.class);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> checks = (List<Map<String, Object>>) r.getBody().get("checks");
        Map<String, Object> consultantCheck = checks.stream()
            .filter(c -> c.get("name").toString().contains("Consultant cohérent"))
            .findFirst().orElseThrow();
        assertThat(consultantCheck.get("passed")).isEqualTo(true);
    }

    // ── optional slot: clear/replace re-runs read() and refreshes fields ─

    @Test
    void optionalSlot_clear_removesItsFields() throws Exception {
        byte[] pv      = buildDocx("Consultant : Jane Doe", "Jours : 1");
        byte[] contrat = buildDocx("Consultant : Jane Doe", "Client : X", "Taux journalier : 1000");
        byte[] notes   = buildDocx("Note : mission exceptionnelle");

        // Preview WITH notes
        ResponseEntity<Map> with = rt.postForEntity(url("/mapping/two-source/preview"),
            multiSourceBody(Map.of("pv", pv, "contrat", contrat, "notes", notes), Map.of()),
            Map.class);
        Map withTarget = (Map) with.getBody().get("target");
        assertThat(withTarget.get("notes"))
            .as("optional notes slot populates the notes field")
            .isEqualTo("mission exceptionnelle");

        // Preview WITHOUT notes — same call minus the slot
        ResponseEntity<Map> without = rt.postForEntity(url("/mapping/two-source/preview"),
            multiSourceBody(Map.of("pv", pv, "contrat", contrat), Map.of()),
            Map.class);
        Map withoutTarget = (Map) without.getBody().get("target");
        assertThat(withoutTarget.get("notes"))
            .as("removing the optional slot clears its from-source field")
            .isIn("", null);
    }

    // ── size limit ─────────────────────────────────────────────────

    @Test
    void sourceLargerThan5MB_isRejected_withFrenchMessage() {
        byte[] big = new byte[6 * 1024 * 1024];  // 6 MiB
        byte[] contrat; try {
            contrat = buildDocx("Consultant : X", "Client : Y", "Taux journalier : 1");
        } catch (IOException e) { throw new RuntimeException(e); }
        ResponseEntity<Map> r = rt.postForEntity(
            url("/mapping/two-source/render"),
            multiSourceBody(Map.of("pv", big, "contrat", contrat), Map.of()),
            Map.class);
        assertThat(r.getStatusCode().value())
            .as("oversize upload → 400, not 500")
            .isEqualTo(400);
        assertThat(r.getBody().get("error").toString())
            .contains("5 Mo");
    }

    // ── draft deletion wipes stored sources ───────────────────────

    @Test
    void deletingADraft_wipesStoredSources_whileIssuedKeepTheirs() throws Exception {
        byte[] pv      = buildDocx("Consultant : Jane Doe", "Jours : 1");
        byte[] contrat = buildDocx("Consultant : Jane Doe", "Client : X", "Taux journalier : 1000");

        // Draft 1 — will be deleted
        String draftId = rt.postForEntity(url("/mapping/two-source/render"),
            multiSourceBody(Map.of("pv", pv, "contrat", contrat), Map.of()),
            Map.class).getBody().get("id").toString();
        // Draft 2 — will be issued (must keep its sources_json)
        String issuedDraftId = rt.postForEntity(url("/mapping/two-source/render"),
            multiSourceBody(Map.of("pv", pv, "contrat", contrat), Map.of()),
            Map.class).getBody().get("id").toString();
        rt.postForEntity(url("/api/v1/documents/" + issuedDraftId + "/issue?force=true"),
            HttpEntity.EMPTY, Map.class);

        // Delete the draft
        rt.exchange(url("/api/v1/documents/" + draftId),
            HttpMethod.DELETE, HttpEntity.EMPTY, Map.class);

        // The deleted draft's row is gone; the issued doc is still present AND
        // re-renderable (its sources_json survives, as proved by /cancel).
        Map h = rt.getForObject(url("/api/v1/history?mapping=two-source"), Map.class);
        List<Map<String, Object>> docs = (List<Map<String, Object>>) h.get("documents");
        assertThat(docs).noneMatch(d -> d.get("id").equals(draftId));

        ResponseEntity<Map> cancel = rt.postForEntity(
            url("/api/v1/documents/" + issuedDraftId + "/cancel"), HttpEntity.EMPTY, Map.class);
        assertThat(cancel.getStatusCode().is2xxSuccessful())
            .as("cancelling the issued doc proves its sources_json survived the sibling's deletion")
            .isTrue();
    }

    @Test
    void legacy_singleSource_body_stillWorks_viaDefaultRead() throws Exception {
        // When a client sends the old {aBase64, filename} shape, the engine
        // must still route the file to the FIRST declared role (here: pv) —
        // no-op for this mapping since 'contrat' is required, so we expect
        // a check failure. The point: no 500, graceful degradation.
        byte[] a = buildDocx("Consultant : X", "Jours : 1");
        ResponseEntity<Map> r = rt.postForEntity(
            url("/mapping/two-source/render"),
            legacyBody(a),
            Map.class);
        assertThat(r.getStatusCode().value())
            .as("legacy call to a 2-source mapping degrades to 400, not 500")
            .isIn(200, 400);
    }

    // ── helpers ──────────────────────────────────────────────────────

    static byte[] buildDocx(String... lines) throws IOException {
        try (var doc = new org.apache.poi.xwpf.usermodel.XWPFDocument();
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            for (String ln : lines) doc.createParagraph().createRun().setText(ln);
            doc.write(baos); return baos.toByteArray();
        }
    }

    static HttpEntity<Map<String, Object>> multiSourceBody(
            Map<String, byte[]> files, Map<String, String> inputs) {
        Map<String, Map<String, String>> sources = new LinkedHashMap<>();
        for (var e : files.entrySet()) {
            sources.put(e.getKey(), Map.of(
                "base64",   Base64.getEncoder().encodeToString(e.getValue()),
                "filename", e.getKey() + ".docx"
            ));
        }
        HttpHeaders h = new HttpHeaders(); h.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(Map.of(
            "sources", sources,
            "inputs",  inputs
        ), h);
    }

    static HttpEntity<Map<String, Object>> legacyBody(byte[] a) {
        HttpHeaders h = new HttpHeaders(); h.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(Map.of(
            "aBase64",  Base64.getEncoder().encodeToString(a),
            "filename", "a.docx",
            "inputs",   Map.of()
        ), h);
    }
}
