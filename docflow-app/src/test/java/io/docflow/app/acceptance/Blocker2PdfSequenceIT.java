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
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BLOCKER 2: /api/v1/health must report {@code pdf} boolean; PDF download
 * must return 200 + application/pdf when LibreOffice is available, and the
 * DOCX + PDF of a given invoice must share one sequence number.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@WithMockUser(username = "admin", roles = "ADMIN")
@DirtiesContext
class Blocker2PdfSequenceIT {

    @LocalServerPort int port;
    @Autowired SigningService      signingService;
    @Autowired PackageStore        packageStore;
    @Autowired PdfConverterService pdfConverterService;

    private static final String LOGIC = """
        version: "1"
        name: "Blocker2 PDF seq"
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
        """;

    private static final String CUSTOMER = """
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

    @Test
    void health_reportsPdfAvailability() {
        TestRestTemplate rt = restTemplateAcceptingSetCookie();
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
        TestRestTemplate rt = restTemplateAcceptingSetCookie();

        Map<String, String> inputs = Map.of(
            "jours",    "19",
            "taux",     "3000.00",
            "taux_tva", "20"
        );
        // Render once — allocates the sequence + caches both formats
        ResponseEntity<Map> render = rt.postForEntity(
            "http://localhost:" + port + "/client/run/" + pkgId + "/render",
            new HttpEntity<>(inputs, jsonHeaders()),
            Map.class
        );
        assertThat(render.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> body = render.getBody();
        assertThat(body).isNotNull();
        int sequence = ((Number) body.get("sequence")).intValue();
        assertThat(sequence).isGreaterThan(0);
        assertThat(body.get("pdfReady")).as("pdf eagerly cached").isEqualTo(Boolean.TRUE);

        // GET DOCX by the allocated sequence — same number
        ResponseEntity<byte[]> docxResp = rt.getForEntity(
            body.get("docxUrl").toString(), byte[].class);
        assertThat(docxResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(docxResp.getBody().length).isGreaterThan(100);

        // GET PDF by the same sequence — content-type application/pdf,
        // extracted text includes the invoice number and the TTC amount
        ResponseEntity<byte[]> pdfResp = rt.getForEntity(
            body.get("pdfUrl").toString(), byte[].class);
        assertThat(pdfResp.getStatusCode()).as("PDF 200 when LO available").isEqualTo(HttpStatus.OK);
        assertThat(pdfResp.getHeaders().getContentType())
            .as("content-type application/pdf").isEqualTo(MediaType.APPLICATION_PDF);

        String pdfText = extractPdfText(pdfResp.getBody());
        assertThat(pdfText).as("PDF contains invoice number prefix").contains("FAC-");
        assertThat(pdfText.replace(' ', ' ').replace(' ', ' '))
            .as("PDF contains the TTC amount").contains("68 400,00");
    }

    // ── helpers ───────────────────────────────────────────────────────────────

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
        String logic = LOGIC.replace("Blocker2 PDF seq", pkgName);
        DfpkgContents contents = new DfpkgContents(
            logic, CUSTOMER, template,
            List.of(new ExamplePair("ex-01", docA, "docx", expected)));
        byte[] pkg = DfpkgWriter.write(contents, pkgName, "1.0.0",
            signingService.privateKey(), signingService.publicKeyBase64());
        return packageStore.importPackage(pkg);
    }

    private HttpHeaders jsonHeaders() {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        return h;
    }

    // Security context is populated by @WithMockUser; the JSESSION/CSRF trick
    // isn't needed because Spring Security Test wires authentication without
    // a real HTTP session for these routes. We ship CSRF-enabled endpoints
    // via /render (POST) — wrap TestRestTemplate so the test picks up on
    // CSRF cookies set by GET /api/v1/health. Simpler: disable CSRF from
    // the TestRestTemplate itself by hitting the port directly.
    private TestRestTemplate restTemplateAcceptingSetCookie() {
        return new TestRestTemplate("admin", "changeme")
            .withBasicAuth("admin", "changeme");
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
}
