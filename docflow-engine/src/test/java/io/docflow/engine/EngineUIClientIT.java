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
 * Phase-regression tests against the REAL HTTP endpoints the UI calls.
 * Boots an isolated engine on a random port, with a tmp mappings/ that
 * holds the cra-facture jar.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EngineUIClientIT {

    static Path tmp;
    static Path mappingsDir;
    static Path dataDir;
    static Path outputDir;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry reg) throws IOException {
        tmp = Files.createTempDirectory("engine-ui-");
        mappingsDir = tmp.resolve("mappings"); Files.createDirectories(mappingsDir);
        dataDir     = tmp.resolve("data");     Files.createDirectories(dataDir);
        outputDir   = tmp.resolve("output");   Files.createDirectories(outputDir);
        // Copy the cra jar in place
        Path jar = Path.of("../docflow-mapping-cra-facture/target/docflow-mapping-cra-facture-1.0.0.jar");
        if (!Files.exists(jar))
            jar = Path.of("docflow-mapping-cra-facture/target/docflow-mapping-cra-facture-1.0.0.jar");
        Files.copy(jar, mappingsDir.resolve("cra.jar"), StandardCopyOption.REPLACE_EXISTING);
        reg.add("docflow.mappings-dir", () -> mappingsDir.toString());
        reg.add("docflow.data-dir",     () -> dataDir.toString());
        reg.add("docflow.output-dir",   () -> outputDir.toString());
    }

    @LocalServerPort int port;
    @Autowired TestRestTemplate rt;

    String url(String p) { return "http://localhost:" + port + p; }

    // ── 1. /preview endpoint exists and returns the right shape ─────────────

    @Test
    void preview_endpointExists_returnsFieldsAndProvisionalNumero() throws Exception {
        byte[] a = buildCraA();
        Map<String, Object> body = Map.of(
            "filename", "A_cra_novembre.docx",
            "aBase64",  Base64.getEncoder().encodeToString(a),
            "inputs",   Map.of()
        );
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/preview"),
            new HttpEntity<>(body, json()), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> m = r.getBody();
        assertThat(m).containsKeys("target", "checks", "numero_provisoire");
        assertThat(m.get("numero_provisoire").toString()).startsWith("FAC-");
    }

    // ── 2. Missing value in A → empty field + red error message ────────────

    @Test
    void preview_missingJours_returnsErrorWithFrenchMessage() throws Exception {
        byte[] a = buildDocx(
            "CRA — Novembre 2026",
            "Client : Atlas Conseil SARL",
            "Mois : Novembre 2026",
            "Taux journalier : 3000"
            // no "Nombre de jours"
        );
        Map<String, Object> body = Map.of(
            "filename", "A.docx",
            "aBase64",  Base64.getEncoder().encodeToString(a),
            "inputs",   Map.of()
        );
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/preview"),
            new HttpEntity<>(body, json()), Map.class);
        assertThat(r.getStatusCode()).as("preview never 500s").isEqualTo(HttpStatus.OK);
        String error = r.getBody().get("error") == null ? "" : r.getBody().get("error").toString();
        assertThat(error).contains("Nombre de jours : introuvable dans le document A");
    }

    // ── 3. /render returns 400 (not 500) with a French message on red check ─

    @Test
    void render_withOutOfRangeJours_returns400WithFrenchMessage() throws Exception {
        // 42 jours is out-of-range → jours_valides fails
        byte[] a = buildDocx(
            "Client : Atlas Conseil SARL", "Mois : Novembre 2026",
            "Nombre de jours : 42", "Taux journalier : 3000"
        );
        Map<String, Object> body = Map.of(
            "filename", "A.docx",
            "aBase64",  Base64.getEncoder().encodeToString(a),
            "inputs",   Map.of("date_facture", "30/11/2026")
        );
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/render"),
            new HttpEntity<>(body, json()), Map.class);
        assertThat(r.getStatusCode()).as("red check → 400 not 500").isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(r.getBody().get("error").toString())
            .contains("vérification")
            .containsAnyOf("échoué", "échouées");
    }

    // ── 4. mois field is from A, labelled "Période" ─────────────────────────

    @Test
    void mois_isFromA_asPeriode() throws Exception {
        byte[] a = buildCraA();
        Map<String, Object> body = Map.of(
            "filename", "A.docx",
            "aBase64",  Base64.getEncoder().encodeToString(a),
            "inputs",   Map.of()
        );
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/preview"),
            new HttpEntity<>(body, json()), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> target = (Map<String, Object>) r.getBody().get("target");
        assertThat(target.get("mois")).isEqualTo("Novembre 2026");
    }

    // ── 5. date_facture defaults to today in dd/MM/yyyy ─────────────────────

    @Test
    void date_facture_defaultsToToday_whenInputEmpty() throws Exception {
        byte[] a = buildCraA();
        Map<String, Object> body = Map.of(
            "filename", "A.docx",
            "aBase64",  Base64.getEncoder().encodeToString(a),
            "inputs",   Map.of("date_facture", "")
        );
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/preview"),
            new HttpEntity<>(body, json()), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> target = (Map<String, Object>) r.getBody().get("target");
        String today = java.time.LocalDate.now()
            .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        assertThat(target.get("date_facture")).isEqualTo(today);
    }

    // ── 6. Integers + percents rendered without decimals ────────────────────

    @Test
    void integers_andPercents_haveNoDecimals() throws Exception {
        byte[] a = buildCraA();
        Map<String, Object> body = Map.of(
            "filename", "A.docx",
            "aBase64",  Base64.getEncoder().encodeToString(a),
            "inputs",   Map.of("date_facture", "30/11/2026", "taux_tva", "20")
        );
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/preview"),
            new HttpEntity<>(body, json()), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> target = (Map<String, Object>) r.getBody().get("target");
        assertThat(target.get("jours").toString()).isEqualTo("19");
        assertThat(target.get("taux_tva").toString()).isEqualTo("20");
    }

    // ── 7. Checks come back with French labels ──────────────────────────────

    @Test
    void checks_haveFrenchLabels() throws Exception {
        byte[] a = buildCraA();
        Map<String, Object> body = Map.of(
            "filename", "A.docx",
            "aBase64",  Base64.getEncoder().encodeToString(a),
            "inputs",   Map.of("date_facture", "30/11/2026")
        );
        ResponseEntity<Map> r = rt.postForEntity(url("/mapping/cra-facture/preview"),
            new HttpEntity<>(body, json()), Map.class);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> checks = (List<Map<String, Object>>) r.getBody().get("checks");
        List<String> names = checks.stream().map(c -> c.get("name").toString()).toList();
        assertThat(names).contains("Total cohérent", "Jours valides", "TVA autorisée");
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private HttpHeaders json() {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        return h;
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
        try (org.apache.poi.xwpf.usermodel.XWPFDocument doc = new org.apache.poi.xwpf.usermodel.XWPFDocument()) {
            for (String l : lines) doc.createParagraph().createRun().setText(l);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
}
