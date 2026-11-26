package io.docflow.app.api;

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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@WithMockUser
class ProjectApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void list_projects_returns_empty_initially() throws Exception {
        mockMvc.perform(get("/api/v1/projects"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").isArray());
    }

    @Test
    void create_project_returns_201() throws Exception {
        String body = """
                {"name":"Test","cloudPolicy":"local"}
                """;
        mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.name").value("Test"));
    }

    @Test
    void get_project_by_id() throws Exception {
        // Create project first
        String body = """
                {"name":"GetMe","cloudPolicy":"local"}
                """;
        MvcResult createResult = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andReturn();

        Map<?, ?> created = objectMapper.readValue(createResult.getResponse().getContentAsString(), Map.class);
        Long id = ((Number) created.get("id")).longValue();

        mockMvc.perform(get("/api/v1/projects/{id}", id))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("GetMe"));
    }

    @Test
    void update_project_name() throws Exception {
        // Create project first
        String createBody = """
                {"name":"Original","cloudPolicy":"local"}
                """;
        MvcResult createResult = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody))
            .andExpect(status().isCreated())
            .andReturn();

        Map<?, ?> created = objectMapper.readValue(createResult.getResponse().getContentAsString(), Map.class);
        Long id = ((Number) created.get("id")).longValue();

        String patchBody = """
                {"name":"Renamed"}
                """;
        mockMvc.perform(patch("/api/v1/projects/{id}", id)
                .contentType(MediaType.APPLICATION_JSON)
                .content(patchBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("Renamed"));
    }

    @Test
    void delete_project_returns_204() throws Exception {
        // Create project first
        String body = """
                {"name":"ToDelete","cloudPolicy":"local"}
                """;
        MvcResult createResult = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andReturn();

        Map<?, ?> created = objectMapper.readValue(createResult.getResponse().getContentAsString(), Map.class);
        Long id = ((Number) created.get("id")).longValue();

        mockMvc.perform(delete("/api/v1/projects/{id}", id))
            .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/projects/{id}", id))
            .andExpect(status().isNotFound());
    }

    @Test
    void get_nonexistent_project_returns_404() throws Exception {
        mockMvc.perform(get("/api/v1/projects/99999"))
            .andExpect(status().isNotFound());
    }
}
