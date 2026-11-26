package io.docflow.app.ui;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.LoadState;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Browser smoke tests: login → project list → document upload flow.
 *
 * Skipped unless DOCFLOW_TEST_URL env var is set (e.g. http://localhost:8080).
 * Run via: DOCFLOW_TEST_URL=http://localhost:8080 mvn test -Dtest=PlaywrightSmokeTest
 *
 * The server must start with docflow.demo=true so project id=1 exists.
 */
@EnabledIfEnvironmentVariable(named = "DOCFLOW_TEST_URL", matches = "http.*")
class PlaywrightSmokeTest {

    private static Playwright playwright;
    private static Browser browser;
    private static String baseUrl;

    @BeforeAll
    static void setup() {
        baseUrl = System.getenv("DOCFLOW_TEST_URL");
        playwright = Playwright.create();
        browser = playwright.chromium().launch();
    }

    @AfterAll
    static void teardown() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @Test
    void login_redirects_to_projects_page() {
        try (BrowserContext context = browser.newContext();
             Page page = context.newPage()) {

            page.navigate(baseUrl + "/ui/login");
            page.waitForLoadState(LoadState.NETWORKIDLE);

            page.fill("input[name='username']", "admin");
            page.fill("input[name='password']", "changeme");
            page.click("button[type='submit']");
            page.waitForURL("**/ui/**");

            String url = page.url();
            assertThat(url).contains("/ui/");
            assertThat(url).as("login must not redirect to error page").doesNotContain("error").doesNotContain("login");
        }
    }

    @Test
    void projects_page_shows_project_list() {
        try (BrowserContext context = browser.newContext();
             Page page = context.newPage()) {

            page.navigate(baseUrl + "/ui/login");
            page.fill("input[name='username']", "admin");
            page.fill("input[name='password']", "changeme");
            page.click("button[type='submit']");
            page.waitForURL("**/ui/**");

            page.navigate(baseUrl + "/ui/projects");
            page.waitForLoadState(LoadState.NETWORKIDLE);

            String title = page.title();
            assertThat(title).isNotBlank();

            String content = page.content();
            assertThat(content).containsAnyOf("project", "Project", "projet", "Projet");
        }
    }

    @Test
    void inbox_upload_file_appears_in_recent_docs() throws Exception {
        try (BrowserContext context = browser.newContext();
             Page page = context.newPage()) {

            // Log in
            page.navigate(baseUrl + "/ui/login");
            page.waitForLoadState(LoadState.NETWORKIDLE);
            page.fill("input[name='username']", "admin");
            page.fill("input[name='password']", "changeme");
            page.click("button[type='submit']");
            page.waitForURL("**/ui/**");

            page.navigate(baseUrl + "/ui/inbox");
            page.waitForLoadState(LoadState.NETWORKIDLE);

            // Create a real file to upload
            Path tempFile = Files.createTempFile("smoke-invoice", ".txt");
            Files.writeString(tempFile, "Invoice 2024\nSubtotal: 1000.00\nVAT: 200.00\nTotal: 1200.00\n");

            try {
                // Trigger the hidden file input directly
                page.locator("input[type='file']").setInputFiles(tempFile);

                // Wait for HTMX to submit the form and receive the response
                page.waitForLoadState(LoadState.NETWORKIDLE);

                // Wait for #upload-status to be populated (HTMX puts the API response there)
                page.waitForSelector("#upload-status:not(:empty)",
                    new Page.WaitForSelectorOptions().setTimeout(10_000));
                String uploadStatus = page.locator("#upload-status").innerText();
                assertThat(uploadStatus).as("upload status must not be blank after upload").isNotBlank();

                // Reload so HTMX hx-trigger='load' refreshes #recent-docs
                page.reload();
                page.waitForLoadState(LoadState.NETWORKIDLE);

                // #recent-docs is populated via hx-get="/api/v1/projects/1/documents" on load
                String recentDocs = page.locator("#recent-docs").innerText();
                assertThat(recentDocs)
                    .as("uploaded filename must appear in recent docs list")
                    .contains("smoke-invoice");
            } finally {
                Files.deleteIfExists(tempFile);
            }
        }
    }
}
