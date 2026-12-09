package io.docflow.app.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * R1: cloudPolicy is no longer user-selectable; every transformation page shows
 * the unified description (processing = 100% local, setup = anonymised examples to Claude).
 * R2: generate endpoint returns 409 when no examples are stored.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@WithMockUser
class TransformationPolicyTextTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper mapper;

    // ── R1: unified description text ─────────────────────────────────────────

    @Test
    void transformationPage_showsUnifiedPolicyText() throws Exception {
        Long txId = createTransformationInProject();

        String html = mockMvc.perform(get("/ui/transformations/" + txId)
                .accept(MediaType.TEXT_HTML))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("anonymis");
        assertThat(html).doesNotContain("Aucune donn");
    }

    @Test
    void project_cloudPolicy_is_always_claude() throws Exception {
        // Sending cloudPolicy=local is silently ignored — always becomes "claude"
        MvcResult r = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Policy Test\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated())
            .andReturn();
        @SuppressWarnings("unchecked")
        Map<String, Object> body = mapper.readValue(r.getResponse().getContentAsString(), Map.class);
        assertThat(body.get("cloudPolicy")).isEqualTo("claude");
    }

    // ── R2: generate endpoint returns 409 with no examples ───────────────────

    @Test
    void generateMappingFromDocs_emptyExamples_returns409() throws Exception {
        Long txId = createTransformationInProject();

        mockMvc.perform(post("/api/v1/transformations/" + txId + "/generate-mapping-from-docs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"examples\":[]}"))
            .andExpect(status().isConflict());
    }

    @Test
    void generateMapping_emptyExamples_returns409() throws Exception {
        Long txId = createTransformationInProject();

        mockMvc.perform(post("/api/v1/transformations/" + txId + "/generate-mapping")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"examples\":[]}"))
            .andExpect(status().isConflict());
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private Long createTransformationInProject() throws Exception {
        MvcResult pr = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Policy Test\"}"))
            .andExpect(status().isCreated())
            .andReturn();
        @SuppressWarnings("unchecked")
        Long pid = ((Number) mapper.readValue(pr.getResponse().getContentAsString(), Map.class).get("id")).longValue();

        MvcResult tr = mockMvc.perform(post("/api/v1/projects/" + pid + "/transformations")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Test TX\"}"))
            .andExpect(status().isCreated())
            .andReturn();
        @SuppressWarnings("unchecked")
        Map<String, Object> tbody = mapper.readValue(tr.getResponse().getContentAsString(), Map.class);
        return ((Number) tbody.get("id")).longValue();
    }
}
