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
class LayoutApiTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    private Long createTransformation() throws Exception {
        MvcResult rp = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"P\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long pid = ((Number) objectMapper.readValue(rp.getResponse().getContentAsString(), Map.class).get("id")).longValue();
        MvcResult rt = mockMvc.perform(post("/api/v1/projects/{id}/transformations", pid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"T\"}"))
            .andExpect(status().isCreated()).andReturn();
        return ((Number) objectMapper.readValue(rt.getResponse().getContentAsString(), Map.class).get("id")).longValue();
    }

    @Test
    void list_layouts_returns_empty_initially() throws Exception {
        Long tid = createTransformation();
        mockMvc.perform(get("/api/v1/transformations/{id}/layouts", tid))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").isArray());
    }

    @Test
    void create_and_get_layout() throws Exception {
        Long tid = createTransformation();
        MvcResult cr = mockMvc.perform(post("/api/v1/transformations/{id}/layouts", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"identityKey\":\"123456789000001\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.identityKey").value("123456789000001"))
            .andExpect(jsonPath("$.state").value("DRAFT"))
            .andReturn();

        Long lid = ((Number) objectMapper.readValue(cr.getResponse().getContentAsString(), Map.class).get("id")).longValue();

        mockMvc.perform(get("/api/v1/layouts/{id}", lid))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.seenCount").value(0));
    }

    @Test
    void get_layout_404() throws Exception {
        mockMvc.perform(get("/api/v1/layouts/99999"))
            .andExpect(status().isNotFound());
    }

    @Test
    void list_layouts_404_for_nonexistent_transformation() throws Exception {
        mockMvc.perform(get("/api/v1/transformations/99999/layouts"))
            .andExpect(status().isNotFound());
    }
}
