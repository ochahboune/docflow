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
class TransformationApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private Long createProject(String name) throws Exception {
        String body = String.format("""
                {"name":"%s","cloudPolicy":"local"}
                """, name);
        MvcResult result = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andReturn();
        Map<?, ?> created = objectMapper.readValue(result.getResponse().getContentAsString(), Map.class);
        return ((Number) created.get("id")).longValue();
    }

    @Test
    void list_transformations_for_project() throws Exception {
        Long projectId = createProject("TxListProject");

        mockMvc.perform(get("/api/v1/projects/{id}/transformations", projectId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").isArray());
    }

    @Test
    void create_transformation_returns_201() throws Exception {
        Long projectId = createProject("TxCreateProject");

        String body = """
                {"name":"MyTransformation","description":"A test transformation"}
                """;
        mockMvc.perform(post("/api/v1/projects/{id}/transformations", projectId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.name").value("MyTransformation"))
            .andExpect(jsonPath("$.projectId").value(projectId));
    }

    @Test
    void get_transformation_by_id() throws Exception {
        Long projectId = createProject("TxGetProject");

        String body = """
                {"name":"GetThisTransformation"}
                """;
        MvcResult createResult = mockMvc.perform(post("/api/v1/projects/{id}/transformations", projectId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andReturn();

        Map<?, ?> created = objectMapper.readValue(createResult.getResponse().getContentAsString(), Map.class);
        Long txId = ((Number) created.get("id")).longValue();

        mockMvc.perform(get("/api/v1/transformations/{id}", txId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("GetThisTransformation"));
    }

    @Test
    void update_transformation() throws Exception {
        Long projectId = createProject("TxUpdateProject");

        String createBody = """
                {"name":"OriginalName"}
                """;
        MvcResult createResult = mockMvc.perform(post("/api/v1/projects/{id}/transformations", projectId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody))
            .andExpect(status().isCreated())
            .andReturn();

        Map<?, ?> created = objectMapper.readValue(createResult.getResponse().getContentAsString(), Map.class);
        Long txId = ((Number) created.get("id")).longValue();

        String patchBody = """
                {"name":"UpdatedName"}
                """;
        mockMvc.perform(patch("/api/v1/transformations/{id}", txId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(patchBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("UpdatedName"));
    }

    @Test
    void list_transformations_for_nonexistent_project_returns_404() throws Exception {
        mockMvc.perform(get("/api/v1/projects/99999/transformations"))
            .andExpect(status().isNotFound());
    }
}
