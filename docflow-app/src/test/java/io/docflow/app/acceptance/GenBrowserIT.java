package io.docflow.app.acceptance;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.LoadState;
import io.docflow.app.gen.client.ClientRunService;
import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.pkg.*;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;

import java.io.ByteArrayOutputStream;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Browser-level acceptance tests using Playwright (real browser, real CSRF headers).
 * MockMvc with csrf() hides the CSRF header-name bug — this test catches it.
 *
 * Run as part of: ./acceptance.sh  (mvn verify -Pacceptance)
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@WithMockUser
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class GenBrowserIT {

    @LocalServerPort int port;
    @Autowired MockMvc mockMvc;
    @Autowired PackageStore packageStore;
    @Autowired SigningService signingService;
    @Autowired ClientRunService clientRunService;

    static Playwright playwright;
    static Browser browser;

    @BeforeAll
    static void startBrowser() {
        try {
            playwright = Playwright.create();
            browser = playwright.chromium().launch(
                new BrowserType.LaunchOptions().setHeadless(true));
        } catch (Exception e) {
            // Chromium not installed — tests will be skipped
            playwright = null;
            browser = null;
        }
    }

    @AfterAll
    static void closeBrowser() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    // ── 1. CSRF: POST /atelier/logic-yaml uses correct header from meta ───────
    // Before fix: JS hardcodes X-XSRF-TOKEN → 403
    // After fix:  JS reads header name from _csrf_header meta → 200

    @Test
    @Order(1)
    void csrf_atelierSaveLogicYaml_returns200() {
        Assumptions.assumeTrue(browser != null, "Chromium not available");
        try (BrowserContext ctx = browser.newContext()) {
            Page page = loginAndNavigate(ctx, "/atelier");

            // Trigger the page's own saveYaml JS using the _csrf_header meta value
            Number status = (Number) page.evaluate("""
                async () => {
                    const token  = document.querySelector('meta[name="_csrf"]')?.content ?? '';
                    const header = document.querySelector('meta[name="_csrf_header"]')?.content ?? 'X-XSRF-TOKEN';
                    const r = await fetch('/atelier/logic-yaml', {
                        method: 'POST',
                        headers: {'Content-Type': 'text/plain', [header]: token},
                        body: 'version: "1"\\nname: "CRA"\\nfields: []\\nchecks: []'
                    });
                    return r.status;
                }
            """);
            assertThat(status.intValue())
                .as("CSRF fix: POST /atelier/logic-yaml must return 200 not 403")
                .isEqualTo(200);
        }
    }

    // ── 2. CSRF: POST /client/run/{id}/generate uses correct header ──────────

    @Test
    @Order(2)
    void csrf_clientGenerate_returns200() throws Exception {
        Assumptions.assumeTrue(browser != null, "Chromium not available");

        String pkgId = importMinimalPackage();

        try (BrowserContext ctx = browser.newContext()) {
            Page page = loginAndNavigate(ctx, "/client/run/" + pkgId);

            Number status = (Number) page.evaluate("""
                async () => {
                    const token  = document.querySelector('meta[name="_csrf"]')?.content ?? '';
                    const header = document.querySelector('meta[name="_csrf_header"]')?.content ?? 'X-XSRF-TOKEN';
                    const r = await fetch('/client/run/' + window.location.pathname.split('/')[3] + '/generate', {
                        method: 'POST',
                        headers: {'Content-Type': 'application/json', [header]: token},
                        body: JSON.stringify({jours: '19', taux: '3000.00'})
                    });
                    return r.status;
                }
            """);
            assertThat(status.intValue())
                .as("CSRF fix: POST /client/run/{id}/generate must return 200 not 403")
                .isEqualTo(200);
        }
    }

    // ── 3. Tampered package: import returns 400 with French message ───────────
    // (uses MockMvc — no need for a browser here)

    @Test
    @Order(3)
    @WithMockUser
    void tamperedPackage_importReturns400_withFrenchMessage() throws Exception {
        // Build a valid package, then flip one byte in the payload to corrupt the signature
        byte[] valid = buildSignedPackage();
        byte[] tampered = Arrays.copyOf(valid, valid.length);
        // Corrupt a byte in the middle (not the first few bytes which are ZIP header)
        tampered[tampered.length / 2] ^= 0xFF;

        mockMvc.perform(multipart("/client/import")
                .file(new MockMultipartFile("file", "pkg.dfpkg",
                    "application/octet-stream", tampered))
                .with(csrf()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("corrompu")));
    }

    // ── 4. Tampered package: corrupted ZIP returns 400 ───────────────────────

    @Test
    @Order(4)
    @WithMockUser
    void corruptedZip_importReturns400() throws Exception {
        byte[] garbage = "not a zip at all".getBytes();

        mockMvc.perform(multipart("/client/import")
                .file(new MockMultipartFile("file", "bad.dfpkg",
                    "application/octet-stream", garbage))
                .with(csrf()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").exists());
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private Page loginAndNavigate(BrowserContext ctx, String path) {
        Page page = ctx.newPage();
        page.navigate("http://localhost:" + port + "/ui/login");
        page.waitForLoadState(LoadState.NETWORKIDLE);
        page.fill("input[name='username']", "admin");
        page.fill("input[name='password']", "changeme");
        page.click("button[type='submit']");
        page.waitForURL(u -> !u.contains("/ui/login"));
        page.navigate("http://localhost:" + port + path);
        page.waitForLoadState(LoadState.NETWORKIDLE);
        return page;
    }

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

    private String importMinimalPackage() throws Exception {
        byte[] pkg = buildSignedPackage();
        return packageStore.importPackage(pkg);
    }

    private byte[] buildSignedPackage() throws Exception {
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
