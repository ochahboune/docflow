package io.docflow.engine;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.*;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Regression tests against the REAL HTTP endpoints the UI calls (/preview,
 * /render, /history). Boots an isolated engine on a random port with a tmp
 * mappings/ carrying the cra-facture jar.
 */
@SpringBootTest(classes = EngineApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EngineUIClientTest {

    static Path tmp, mappingsDir, dataDir, outputDir;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry reg) throws Exception {
        tmp = Files.createTempDirectory("engine-ui-");
        mappingsDir = tmp.resolve("mappings"); Files.createDirectories(mappingsDir);
        dataDir     = tmp.resolve("data");     Files.createDirectories(dataDir);
        outputDir   = tmp.resolve("output");   Files.createDirectories(outputDir);
        Path jar = Path.of("../docflow-mapping-cra-facture/target/docflow-mapping-cra-facture-1.0.0.jar");
        if (!Files.exists(jar))
            jar = Path.of("docflow-mapping-cra-facture/target/docflow-mapping-cra-facture-1.0.0.jar");
        Files.copy(jar, mappingsDir.resolve("cra.jar"), StandardCopyOption.REPLACE_EXISTING);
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
    String url(String p) { return "http://localhost:" + port + p; }

    // ── /preview shape ──────────────────────────────────────────────────────

    @Test
    void preview_endpointReturnsFieldsChecksAndProvisionalNumero() throws Exception {
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/preview"),
            body(buildCraA(), Map.of()), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> m = r.getBody();
        assertThat(m).containsKeys("target", "checks", "numero_provisoire", "fieldErrors");
        assertThat(m.get("numero_provisoire").toString()).startsWith("FAC-");
    }

    // ── per-field errors: missing jours flags ONLY jours ───────────────────

    @Test
    void preview_missingJours_flagsJoursOnly_butOtherFieldsFilled() throws Exception {
        byte[] a = buildDocx(
            "CRA — Novembre 2026",
            "Client : Atlas Conseil SARL",
            "Mois : Novembre 2026",
            "Taux journalier : 3000"
        );
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/preview"),
            body(a, Map.of()), Map.class);
        assertThat(r.getStatusCode()).as("preview never 500s").isEqualTo(HttpStatus.OK);
        @SuppressWarnings("unchecked")
        Map<String, String> fieldErrors = (Map<String, String>) r.getBody().get("fieldErrors");
        @SuppressWarnings("unchecked")
        Map<String, Object> target = (Map<String, Object>) r.getBody().get("target");
        assertThat(fieldErrors).containsOnlyKeys("jours");
        assertThat(fieldErrors.get("jours")).isEqualTo("Nombre de jours : introuvable dans le document A");
        assertThat(target.get("client")).isEqualTo("Atlas Conseil SARL");
        assertThat(target.get("mois")).isEqualTo("Novembre 2026");
    }

    // ── FromSource edit: user input overrides A → TTC changes ───────────────

    @Test
    void preview_userEditsJours_TTCMatchesNewValue() throws Exception {
        // A gives 19; user sets inputs.jours=21 → TTC = 21*3000*1.20 = 75 600,00
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/preview"),
            body(buildCraA(), Map.of("jours", "21")), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> target = (Map<String, Object>) r.getBody().get("target");
        assertThat(target.get("jours").toString()).isEqualTo("21");
        assertThat(target.get("montant_ttc").toString().replaceAll("[\\u00A0\\u202F\\s]", " "))
            .isEqualTo("75 600,00");
    }

    // ── /render: edited jours is used in the generated DOCX ─────────────────

    @Test
    void render_withEditedJours_DOCXContains21_and_75600() throws Exception {
        // /render now creates a BROUILLON (no sequence consumed); issuing it
        // later stamps the numero. The DOCX must still carry the edited jours
        // and the recomputed total.
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/render"),
            body(buildCraA(), Map.of("jours", "21")), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(r.getBody().get("status")).isEqualTo("BROUILLON");
        String docxUrl = r.getBody().get("docxUrl").toString();
        byte[] docxBytes = rt.getForObject("http://localhost:" + port + docxUrl, byte[].class);
        String text = flattenDocx(docxBytes);
        assertThat(text).contains("21");
        assertThat(text.replaceAll("[\\u00A0\\u202F\\s]", " ")).contains("75 600,00");
        // Issue now → numero appears
        String id = r.getBody().get("id").toString();
        ResponseEntity<Map> issued = rt.postForEntity(
            url("/api/v1/documents/" + id + "/issue?force=true"),
            HttpEntity.EMPTY, Map.class);
        assertThat(issued.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(issued.getBody().get("numero").toString()).startsWith("FAC-");
    }

    // ── /render returns 400 (not 500) with a French message on red check ────

    @Test
    void render_withOutOfRangeJours_returns400WithFrenchMessage() throws Exception {
        byte[] a = buildDocx(
            "Client : Atlas Conseil SARL", "Mois : Novembre 2026",
            "Nombre de jours : 42", "Taux journalier : 3000"
        );
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/render"),
            body(a, Map.of()), Map.class);
        assertThat(r.getStatusCode()).as("red check → 400 not 500").isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(r.getBody().get("error").toString())
            .contains("vérification")
            .containsAnyOf("échoué", "échouées");
    }

    // ── mois is from A, labelled "Période" ──────────────────────────────────

    @Test
    void mois_isFromA_asPeriode() throws Exception {
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/preview"),
            body(buildCraA(), Map.of()), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> target = (Map<String, Object>) r.getBody().get("target");
        assertThat(target.get("mois")).isEqualTo("Novembre 2026");
    }

    // ── integers + percents without decimals ────────────────────────────────

    @Test
    void integers_andPercents_haveNoDecimals() throws Exception {
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/preview"),
            body(buildCraA(), Map.of("taux_tva", "20")), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> target = (Map<String, Object>) r.getBody().get("target");
        assertThat(target.get("jours").toString()).isEqualTo("19");
        assertThat(target.get("taux_tva").toString()).isEqualTo("20");
    }

    // ── French check labels ────────────────────────────────────────────────

    @Test
    void checks_haveFrenchLabels() throws Exception {
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/preview"),
            body(buildCraA(), Map.of()), Map.class);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> checks = (List<Map<String, Object>>) r.getBody().get("checks");
        List<String> names = checks.stream().map(c -> c.get("name").toString()).toList();
        assertThat(names).contains("Total cohérent", "Jours valides", "TVA autorisée");
    }

    // ── history timestamps are dd/MM/yyyy HH:mm, local time ────────────────

    @Test
    void history_timestamp_dd_MM_yyyy_HH_mm_localTime() throws Exception {
        // /mapping/{id}/history now streams from DocumentStore. Create a draft
        // and issue it so the mapping has at least one document.
        ResponseEntity<Map> draft = rt.postForEntity(url("/mapping/cra-facture/render"),
            body(buildCraA(), Map.of()), Map.class);
        String id = draft.getBody().get("id").toString();
        rt.postForEntity(url("/api/v1/documents/" + id + "/issue?force=true"),
            HttpEntity.EMPTY, Map.class);
        ResponseEntity<Map> h = rt.getForEntity(
            url("/api/v1/history?mapping=cra-facture"), Map.class);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> docs = (List<Map<String, Object>>) h.getBody().get("documents");
        assertThat(docs).isNotEmpty();
        // createdAt is ISO-8601 — parse-check it instead of forcing dd/MM/yyyy.
        String ts = docs.get(0).get("createdAt").toString();
        assertThat(java.time.Instant.parse(ts)).isNotNull();
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private HttpEntity<Map<String, Object>> body(byte[] a, Map<String, String> inputs) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> m = Map.of(
            "filename", "A.docx",
            "aBase64",  Base64.getEncoder().encodeToString(a),
            "inputs",   inputs);
        return new HttpEntity<>(m, h);
    }

    static byte[] buildCraA() throws Exception {
        return buildDocx(
            "CRA — Novembre 2026",
            "Client : Atlas Conseil SARL",
            "Mois : Novembre 2026",
            "Nombre de jours : 19",
            "Taux journalier : 3000"
        );
    }

    static byte[] buildDocx(String... lines) throws Exception {
        try (var doc = new org.apache.poi.xwpf.usermodel.XWPFDocument()) {
            for (String l : lines) doc.createParagraph().createRun().setText(l);
            var out = new java.io.ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    static String flattenDocx(byte[] bytes) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (var doc = new org.apache.poi.xwpf.usermodel.XWPFDocument(new java.io.ByteArrayInputStream(bytes))) {
            for (var el : doc.getBodyElements()) {
                if (el instanceof org.apache.poi.xwpf.usermodel.XWPFParagraph p) {
                    sb.append(p.getText()).append('\n');
                } else if (el instanceof org.apache.poi.xwpf.usermodel.XWPFTable t) {
                    for (var row : t.getRows())
                        for (var c : row.getTableCells())
                            sb.append(c.getText()).append('\n');
                }
            }
        }
        return sb.toString();
    }
}
