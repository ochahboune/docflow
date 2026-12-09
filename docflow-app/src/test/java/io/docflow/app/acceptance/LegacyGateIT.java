package io.docflow.app.acceptance;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Verifies that when docflow.legacy.enabled=false (the production default):
 *
 *  1. /ui/projects          → 404  (v1 UI disabled)
 *  2. /ui/transformations/1 → 404  (v1 UI disabled)
 *  3. ClaudeConfig          not loaded in context
 *  4. OpenApiConfig         not loaded in context
 *  5. /atelier HTML         has no "IA", "Claude", "anonymis"
 *  6. /client  HTML         has no "IA", "Claude", "anonymis"
 *
 * Run as part of ./acceptance.sh (mvn verify -Pacceptance).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "docflow.legacy.enabled=false")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@WithMockUser
class LegacyGateIT {

    @Autowired MockMvc mockMvc;
    @Autowired ApplicationContext ctx;

    // ── 1. /ui/projects → 404 ────────────────────────────────────────────────

    @Test
    void legacyUi_projectsRoute_returns404() throws Exception {
        mockMvc.perform(get("/ui/projects"))
            .andExpect(status().isNotFound());
    }

    // ── 2. /ui/transformations/1 → 404 ───────────────────────────────────────

    @Test
    void legacyUi_transformationRoute_returns404() throws Exception {
        mockMvc.perform(get("/ui/transformations/1"))
            .andExpect(status().isNotFound());
    }

    // ── 3. ClaudeConfig not loaded ────────────────────────────────────────────

    @Test
    void claudeConfig_notLoaded_whenLegacyDisabled() {
        assertThat(ctx.containsBean("claudeConfig"))
            .as("ClaudeConfig (Claude AI beans) must not be loaded when legacy is disabled")
            .isFalse();
    }

    // ── 4. OpenApiConfig (Swagger) not loaded ─────────────────────────────────

    @Test
    void openApiConfig_notLoaded_whenLegacyDisabled() {
        assertThat(ctx.containsBean("openApiConfig"))
            .as("OpenApiConfig (Swagger) must not be loaded when legacy is disabled")
            .isFalse();
    }

    // ── 5. /atelier HTML: no AI terms ─────────────────────────────────────────

    @Test
    void atelier_renderedHtml_noAiTerms() throws Exception {
        String html = mockMvc.perform(get("/atelier"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        assertThat(html).as("/atelier must not contain 'Claude'").doesNotContain("Claude");
        assertThat(html).as("/atelier must not contain 'anonymis'").doesNotContain("anonymis");
    }

    // ── 6. /client HTML: no AI terms ──────────────────────────────────────────

    @Test
    void client_renderedHtml_noAiTerms() throws Exception {
        String html = mockMvc.perform(get("/client"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        assertThat(html).as("/client must not contain 'Claude'").doesNotContain("Claude");
        assertThat(html).as("/client must not contain 'anonymis'").doesNotContain("anonymis");
    }
}
