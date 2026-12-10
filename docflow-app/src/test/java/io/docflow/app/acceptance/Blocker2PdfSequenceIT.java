package io.docflow.app.acceptance;

import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.render.PdfConverterService;
import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.pkg.DfpkgContents;
import io.docflow.core.gen.pkg.DfpkgWriter;
import io.docflow.core.gen.pkg.ExamplePair;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BLOCKER 2: /api/v1/health reports {@code pdf}; PDF download returns
 * {@code application/pdf} and shares a single sequence number with its DOCX.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class Blocker2PdfSequenceIT {

    @LocalServerPort int port;
    @Autowired SigningService      signingService;
    @Autowired PackageStore        packageStore;
    @Autowired PdfConverterService pdfConverterService;

    private String session;
    private String csrf;

    @Test
    void health_reportsPdfAvailability() {
        TestRestTemplate rt = new TestRestTemplate();
        ResponseEntity<Map> resp = rt.getForEntity(
            "http://localhost:" + port + "/api/v1/health", Map.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getBody()).containsKey("pdf");
        assertThat(resp.getBody().get("pdf")).isEqualTo(pdfConverterService.isAvailable());
    }

    @Test
    void render_pdfAndDocxShareSameSequence() throws Exception {
        Assumptions.assumeTrue(pdfConverterService.isAvailable(),
            "LibreOffice not installed on this host — install libreoffice to run this test.");

        String pkgId = buildAndImportPackage();
        TestRestTemplate rt = new TestRestTemplate();
        String base = "http://localhost:" + port;
        login(rt, base);

        Map<String, String> inputs = Map.of(
            "jours",    "19",
            "taux",     "3000.00",
            "taux_tva", "20"
        );
        // POST /render — allocates seq + caches both formats
        HttpHeaders renderHeaders = new HttpHeaders();
        renderHeaders.setContentType(MediaType.APPLICATION_JSON);
        renderHeaders.add(HttpHeaders.COOKIE, "JSESSIONID=" + session);
        if (csrf != null) renderHeaders.add("X-CSRF-TOKEN", csrf);
        ResponseEntity<Map> render = rt.exchange(
            base + "/client/run/" + pkgId + "/render",
            HttpMethod.POST,
            new HttpEntity<>(inputs, renderHeaders),
            Map.class
        );
        assertThat(render.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> body = render.getBody();
        assertThat(body).isNotNull();
        int sequence = ((Number) body.get("sequence")).intValue();
        assertThat(sequence).isGreaterThan(0);
        assertThat(body.get("pdfReady")).as("pdf eagerly cached").isEqualTo(Boolean.TRUE);

        HttpHeaders getHeaders = new HttpHeaders();
        getHeaders.add(HttpHeaders.COOKIE, "JSESSIONID=" + session);

        // GET DOCX by the allocated sequence (URLs come back relative; prepend host)
        ResponseEntity<byte[]> docxResp = rt.exchange(
            base + body.get("docxUrl").toString(), HttpMethod.GET,
            new HttpEntity<>(getHeaders), byte[].class);
        assertThat(docxResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(docxResp.getBody().length).isGreaterThan(100);

        // GET PDF by the same sequence
        ResponseEntity<byte[]> pdfResp = rt.exchange(
            base + body.get("pdfUrl").toString(), HttpMethod.GET,
            new HttpEntity<>(getHeaders), byte[].class);
        assertThat(pdfResp.getStatusCode()).as("PDF 200 when LO available").isEqualTo(HttpStatus.OK);
        assertThat(pdfResp.getHeaders().getContentType())
            .as("content-type application/pdf").isEqualTo(MediaType.APPLICATION_PDF);

        String pdfText = extractPdfText(pdfResp.getBody());
        assertThat(pdfText).as("PDF contains invoice number prefix").contains("FAC-");
        // Normalise all unicode whitespace (U+00A0 NBSP, U+202F narrow NBSP, regular space)
        // so the assertion doesn't fail on invisible character differences from the PDF renderer.
        String normalised = pdfText.replaceAll("[\\u00A0\\u202F\\s]+", " ");
        assertThat(normalised).as("PDF contains the TTC amount").contains("68 400,00");
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private void login(TestRestTemplate rt, String base) {
        ResponseEntity<String> loginGet = rt.getForEntity(base + "/ui/login", String.class);
        String setCookie = loginGet.getHeaders().getFirst("Set-Cookie");
        session = extractCookie(setCookie, "JSESSIONID");
        String loginCsrf = extractHiddenField(loginGet.getBody(), "_csrf");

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

        // Fetch /client to get an authenticated CSRF meta token
        HttpHeaders authH = new HttpHeaders();
        authH.add(HttpHeaders.COOKIE, "JSESSIONID=" + session);
        ResponseEntity<String> clientPage = rt.exchange(
            base + "/client", HttpMethod.GET, new HttpEntity<>(authH), String.class);
        csrf = extractMeta(clientPage.getBody(), "_csrf");
    }

    private String buildAndImportPackage() throws Exception {
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        byte[] template = buildDocx(
            "Facture : {{numero_sequence}}",
            "Montant TTC : {{montant_ttc}}"
        );
        Map<String, Object> expected = Map.of(
            "montant_ht",  "57000.00",
            "montant_tva", "11400.00",
            "montant_ttc", "68400.00"
        );
        String pkgName = "Blocker2 " + UUID.randomUUID().toString().substring(0, 8);
        String logic = """
            version: "1"
            name: "%s"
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
              - name: montant_tva
                type: amount
                source: formula
                formula: "round(montant_ht * taux_tva / 100, 2)"
              - name: montant_ttc
                type: amount
                source: formula
                formula: "montant_ht + montant_tva"
              - name: numero_sequence
                type: id
                source: sequence
                format: "FAC-{yyyy}-{seq:4}"
            checks: []
            """.formatted(pkgName);
        String customer = """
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
        DfpkgContents contents = new DfpkgContents(
            logic, customer, template,
            List.of(new ExamplePair("ex-01", docA, "docx", expected)));
        byte[] pkg = DfpkgWriter.write(contents, pkgName, "1.0.0",
            signingService.privateKey(), signingService.publicKeyBase64());
        return packageStore.importPackage(pkg);
    }

    private static byte[] buildDocx(String... lines) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static String extractPdfText(byte[] pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf)) {
            PDFTextStripper s = new PDFTextStripper();
            s.setSortByPosition(true);
            return s.getText(d);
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
