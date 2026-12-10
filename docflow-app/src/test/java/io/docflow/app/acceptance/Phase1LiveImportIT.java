package io.docflow.app.acceptance;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 1 BLOCKER reproduction: drives the atelier through the REAL HTTP
 * endpoints the UI calls (form login, multipart uploads, JSON define-field,
 * POST /atelier/test, GET /atelier/export, POST /client/import) and asserts
 * the final import returns 200, not 400 "Paquet modifié ou corrompu".
 *
 * <p>Uses {@link DynamicPropertySource} to point {@code docflow.data-dir} at
 * a per-class {@code @TempDir}, so pre-existing workspace state can't mask
 * the bug being reproduced.</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext
class Phase1LiveImportIT {

    @TempDir(cleanup = org.junit.jupiter.api.io.CleanupMode.ON_SUCCESS)
    static Path dataDir;

    @DynamicPropertySource
    static void dataDir(DynamicPropertyRegistry reg) {
        reg.add("docflow.data-dir", () -> dataDir.toString());
    }

    @LocalServerPort int port;

    private static String session;    // JSESSIONID after form login
    private static String csrf;       // _csrf token for POSTs

    @Test
    void liveFlow_atelierUploadsClicksTestExportClientImport_returns200() throws Exception {
        TestRestTemplate rt = new TestRestTemplate();
        String base = "http://localhost:" + port;

        login(rt, base);

        // 1. Upload A (DOCX) via multipart
        byte[] craDocx = buildDocx(
            "CRA — Novembre 2026",
            "Client : Atlas Conseil SARL",
            "Nombre de jours : 19",
            "Taux journalier : 3000"
        );
        upload(rt, base, "/atelier/upload-a", "cra-novembre.docx", craDocx);

        // 2. Upload B attendu (DOCX). loadDocumentBExpected auto-seeds the template.
        byte[] factureDocx = buildDocx(
            "Facture : FAC-2026-0001",
            "Date : 30/11/2026",
            "Client : Atlas Conseil SARL",
            "Nombre de jours : 19",
            "Taux journalier : 3000",
            "Taux TVA : 20",
            "Montant HT : 57 000,00",
            "Montant TVA : 11 400,00",
            "Montant TTC : 68 400,00",
            "En lettres : soixante-huit mille quatre cents dirhams"
        );
        upload(rt, base, "/atelier/upload-b-expected", "facture-attendue.docx", factureDocx);

        // 3. Define 10 fields via POST /atelier/define-field (the real HTTP endpoint,
        //    which is what the UI dialog POSTs after the user confirms each click).
        defineField(rt, base, "numero_facture", "sequence", "FAC-2026-0001", "id",   null,  null, null, null);
        defineField(rt, base, "date_facture",   "input",    "30/11/2026",    "date", null,  null, "30/11/2026", null);
        defineField(rt, base, "client",         "from_a",   "Atlas Conseil SARL", "text", null, null, null, null);
        defineField(rt, base, "jours",          "from_a",   "19",            "number", null, null, null, null);
        defineField(rt, base, "taux",           "from_a",   "3000",          "number", null, null, null, null);
        defineField(rt, base, "taux_tva",       "input",    "20",            "number", null, null, "20", null);
        defineField(rt, base, "montant_ht",     "formula",  "57 000,00",     "amount", null, "jours * taux", null, null);
        defineField(rt, base, "montant_tva",    "formula",  "11 400,00",     "amount", null,
            "round(montant_ht * taux_tva / 100, 2)", null, null);
        defineField(rt, base, "montant_ttc",    "formula",  "68 400,00",     "amount", null,
            "montant_ht + montant_tva", null, null);
        defineField(rt, base, "montant_en_lettres", "formula",
            "soixante-huit mille quatre cents dirhams", "text", null, "words_fr(montant_ttc)", null, null);

        // 4. POST /atelier/test → 10/10
        ResponseEntity<java.util.Map> testResp = post(rt, base, "/atelier/test", null, java.util.Map.class);
        assertThat(testResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        Object fields = testResp.getBody().get("fields");
        assertThat((java.util.List<?>) fields).as("10 fields reported").hasSize(10);
        // Detailed failure diagnostic
        java.util.List<java.util.Map<String, Object>> fs = (java.util.List) fields;
        for (java.util.Map<String, Object> f : fs) {
            assertThat(f.get("matched"))
                .as("field %s: %s", f.get("name"), f.get("error"))
                .isEqualTo(true);
        }
        assertThat(testResp.getBody().get("passed"))
            .as("POST /atelier/test → allPassed").isEqualTo(true);

        // 5. GET /atelier/export → .dfpkg
        ResponseEntity<byte[]> exportResp = authGet(rt, base, "/atelier/export", byte[].class);
        assertThat(exportResp.getStatusCode()).as("GET /atelier/export").isEqualTo(HttpStatus.OK);
        byte[] dfpkg = exportResp.getBody();
        assertThat(dfpkg).isNotNull();
        assertThat(dfpkg.length).isGreaterThan(500);

        // 6. POST /client/import → the WHOLE POINT — must be 200, not "Paquet modifié ou corrompu".
        ResponseEntity<java.util.Map> importResp = uploadWithTypedResponse(
            rt, base, "/client/import", "cra-facture.dfpkg", dfpkg);
        if (importResp.getStatusCode() != HttpStatus.OK) {
            // Surface the real error so we can diagnose
            throw new AssertionError("Import failed with status " + importResp.getStatusCode()
                + " and body: " + importResp.getBody());
        }
        assertThat(importResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(importResp.getBody()).containsKey("id");
    }

    // ── HTTP helpers ─────────────────────────────────────────────────────────

    private void login(TestRestTemplate rt, String base) {
        // 1. GET /ui/login to collect CSRF + session
        ResponseEntity<String> loginGet = rt.getForEntity(base + "/ui/login", String.class);
        String setCookie = loginGet.getHeaders().getFirst("Set-Cookie");
        session = extractCookie(setCookie, "JSESSIONID");
        String loginCsrf = extractHiddenField(loginGet.getBody(), "_csrf");

        // 2. POST /ui/login
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        if (session != null) h.add(HttpHeaders.COOKIE, "JSESSIONID=" + session);
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("username", "admin");
        form.add("password", "changeme");
        if (loginCsrf != null) form.add("_csrf", loginCsrf);
        ResponseEntity<String> loginResp = rt.exchange(
            base + "/ui/login", HttpMethod.POST, new HttpEntity<>(form, h), String.class);
        String setCookie2 = loginResp.getHeaders().getFirst("Set-Cookie");
        String newSession = extractCookie(setCookie2, "JSESSIONID");
        if (newSession != null) session = newSession;

        // 3. GET /atelier to get the authenticated CSRF token
        ResponseEntity<String> atelier = rt.exchange(
            base + "/atelier", HttpMethod.GET, authOnly(), String.class);
        assertThat(atelier.getStatusCode()).as("auth → /atelier 200").isEqualTo(HttpStatus.OK);
        csrf = extractMeta(atelier.getBody(), "_csrf");
        assertThat(csrf).as("CSRF token present").isNotBlank();
    }

    private HttpEntity<?> authOnly() {
        HttpHeaders h = new HttpHeaders();
        if (session != null) h.add(HttpHeaders.COOKIE, "JSESSIONID=" + session);
        return new HttpEntity<>(h);
    }

    private <T> ResponseEntity<T> authGet(TestRestTemplate rt, String base, String path, Class<T> type) {
        return rt.exchange(base + path, HttpMethod.GET, authOnly(), type);
    }

    private void upload(TestRestTemplate rt, String base, String path,
                        String filename, byte[] bytes) {
        ResponseEntity<String> r = uploadWithTypedResponse(rt, base, path, filename, bytes, String.class);
        assertThat(r.getStatusCode()).as("POST %s → 200", path).isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<java.util.Map> uploadWithTypedResponse(
            TestRestTemplate rt, String base, String path, String filename, byte[] bytes) {
        return uploadWithTypedResponse(rt, base, path, filename, bytes, java.util.Map.class);
    }

    private <T> ResponseEntity<T> uploadWithTypedResponse(
            TestRestTemplate rt, String base, String path, String filename, byte[] bytes, Class<T> type) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.MULTIPART_FORM_DATA);
        if (session != null) h.add(HttpHeaders.COOKIE, "JSESSIONID=" + session);
        if (csrf != null)    h.add("X-CSRF-TOKEN", csrf);
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(bytes) {
            @Override public String getFilename() { return filename; }
        });
        return rt.exchange(base + path, HttpMethod.POST, new HttpEntity<>(body, h), type);
    }

    private void defineField(TestRestTemplate rt, String base,
                             String fieldName, String source, String clickedValue, String typeHint,
                             String docALineText, String formula, String defaultValue, String format) {
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("fieldName", fieldName);
        body.put("source", source);
        body.put("clickedValue", clickedValue);
        body.put("typeHint", typeHint);
        if (docALineText != null) body.put("docALineText", docALineText);
        if (formula != null)      body.put("formula", formula);
        if (defaultValue != null) body.put("defaultValue", defaultValue);
        if (format != null)       body.put("format", format);
        ResponseEntity<java.util.Map> r = post(rt, base, "/atelier/define-field", body, java.util.Map.class);
        assertThat(r.getStatusCode())
            .as("POST /atelier/define-field %s (%s) → 200", fieldName, source)
            .isEqualTo(HttpStatus.OK);
    }

    private <T, B> ResponseEntity<T> post(TestRestTemplate rt, String base, String path,
                                          B body, Class<T> type) {
        HttpHeaders h = new HttpHeaders();
        if (body != null) h.setContentType(MediaType.APPLICATION_JSON);
        if (session != null) h.add(HttpHeaders.COOKIE, "JSESSIONID=" + session);
        if (csrf != null)    h.add("X-CSRF-TOKEN", csrf);
        HttpEntity<B> req = new HttpEntity<>(body, h);
        return rt.exchange(base + path, HttpMethod.POST, req, type);
    }

    private static byte[] buildDocx(String... lines) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static String extractCookie(String setCookie, String name) {
        if (setCookie == null) return null;
        for (String part : setCookie.split(";")) {
            String p = part.trim();
            if (p.startsWith(name + "=")) return p.substring(name.length() + 1);
        }
        return null;
    }

    private static String extractHiddenField(String html, String name) {
        if (html == null) return null;
        int idx = html.indexOf("name=\"" + name + "\"");
        if (idx < 0) return null;
        int v = html.indexOf("value=\"", idx);
        if (v < 0) return null;
        int start = v + 7;
        int end = html.indexOf('"', start);
        return end > start ? html.substring(start, end) : null;
    }

    private static String extractMeta(String html, String name) {
        if (html == null) return null;
        int idx = html.indexOf("name=\"" + name + "\"");
        if (idx < 0) return null;
        int v = html.indexOf("content=\"", idx);
        if (v < 0) return null;
        int start = v + 9;
        int end = html.indexOf('"', start);
        return end > start ? html.substring(start, end) : null;
    }
}
