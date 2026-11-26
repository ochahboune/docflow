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
class ExampleApiTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    private Long createProject() throws Exception {
        MvcResult r = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"P\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        return ((Number) objectMapper.readValue(r.getResponse().getContentAsString(), Map.class).get("id")).longValue();
    }

    private Long createTransformation(Long projectId) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/v1/projects/{id}/transformations", projectId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"T\"}"))
            .andExpect(status().isCreated()).andReturn();
        return ((Number) objectMapper.readValue(r.getResponse().getContentAsString(), Map.class).get("id")).longValue();
    }

    @Test
    void list_examples_returns_empty_initially() throws Exception {
        Long tid = createTransformation(createProject());
        mockMvc.perform(get("/api/v1/transformations/{id}/examples", tid))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").isArray());
    }

    @Test
    void create_and_get_example() throws Exception {
        Long tid = createTransformation(createProject());

        MvcResult cr = mockMvc.perform(post("/api/v1/transformations/{id}/examples", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"documentPath\":\"/docs/inv001.pdf\",\"expectedJson\":\"{\\\"total\\\":1200}\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.documentPath").value("/docs/inv001.pdf"))
            .andReturn();

        Long eid = ((Number) objectMapper.readValue(cr.getResponse().getContentAsString(), Map.class).get("id")).longValue();

        mockMvc.perform(get("/api/v1/examples/{id}", eid))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.expectedJson").value("{\"total\":1200}"));
    }

    @Test
    void update_example_expected_json() throws Exception {
        Long tid = createTransformation(createProject());
        MvcResult cr = mockMvc.perform(post("/api/v1/transformations/{id}/examples", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"documentPath\":\"/docs/inv.pdf\",\"expectedJson\":\"{}\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long eid = ((Number) objectMapper.readValue(cr.getResponse().getContentAsString(), Map.class).get("id")).longValue();

        mockMvc.perform(patch("/api/v1/examples/{id}", eid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedJson\":\"{\\\"total\\\":999}\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.expectedJson").value("{\"total\":999}"));
    }

    @Test
    void delete_example_returns_204() throws Exception {
        Long tid = createTransformation(createProject());
        MvcResult cr = mockMvc.perform(post("/api/v1/transformations/{id}/examples", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"documentPath\":\"/docs/x.pdf\",\"expectedJson\":\"{}\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long eid = ((Number) objectMapper.readValue(cr.getResponse().getContentAsString(), Map.class).get("id")).longValue();

        mockMvc.perform(delete("/api/v1/examples/{id}", eid))
            .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/examples/{id}", eid))
            .andExpect(status().isNotFound());
    }

    @Test
    void list_examples_404_for_nonexistent_transformation() throws Exception {
        mockMvc.perform(get("/api/v1/transformations/99999/examples"))
            .andExpect(status().isNotFound());
    }
}
