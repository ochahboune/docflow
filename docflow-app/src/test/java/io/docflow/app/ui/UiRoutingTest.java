package io.docflow.app.ui;

import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UiRoutingTest {

    @Autowired
    private MockMvc mockMvc;

    // ── UI-1: root redirects ──────────────────────────────────────────────

    @Test
    @WithMockUser
    void getRoot_redirectsToAtelier() throws Exception {
        mockMvc.perform(get("/"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/atelier"));
    }

    @Test
    @WithMockUser
    void getUi_redirectsToProjects() throws Exception {
        mockMvc.perform(get("/ui"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/ui/projects"));
    }

    @Test
    @WithMockUser
    void getUiSlash_redirectsToProjects() throws Exception {
        mockMvc.perform(get("/ui/"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/ui/projects"));
    }

    @Test
    void getRoot_unauthenticated_blocked() throws Exception {
        // With httpBasic + formLogin configured, unauthenticated requests are challenged
        mockMvc.perform(get("/"))
            .andExpect(status().is4xxClientError()); // 401 from httpBasic challenge
    }

    // ── UI-1: custom error controller — HTML path ─────────────────────────

    @Test
    @WithMockUser
    void errorController_404_rendersHtmlPage() throws Exception {
        mockMvc.perform(get("/error")
                .accept(MediaType.TEXT_HTML)
                .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 404)
                .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/ui/no-such-page"))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML));
    }

    @Test
    @WithMockUser
    void errorController_500_rendersHtmlPage() throws Exception {
        mockMvc.perform(get("/error")
                .accept(MediaType.TEXT_HTML)
                .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500)
                .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/ui/projects"))
            .andExpect(status().isInternalServerError())
            .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML));
    }

    // ── UI-1: custom error controller — JSON path (API clients) ──────────

    @Test
    @WithMockUser
    void errorController_404_returnsJsonForApiClients() throws Exception {
        mockMvc.perform(get("/error")
                .accept(MediaType.APPLICATION_JSON)
                .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 404)
                .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/v1/no-such-endpoint"))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.status").value(404))
            .andExpect(jsonPath("$.path").value("/api/v1/no-such-endpoint"));
    }

    // ── UI-7: OpenAPI spec endpoint ───────────────────────────────────────

    @Test
    void getOpenApiJson_returns200WithApiPaths() throws Exception {
        mockMvc.perform(get("/api/openapi.json")
                .accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.paths['/api/v1/projects']").exists());
    }

    @Test
    void getSwaggerUi_redirectsToIndex() throws Exception {
        // springdoc redirects /api/docs → /api/docs/swagger-ui/index.html
        mockMvc.perform(get("/api/docs"))
            .andExpect(status().is3xxRedirection());
    }
}
