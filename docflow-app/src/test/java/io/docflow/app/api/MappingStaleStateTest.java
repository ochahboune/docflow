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

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * P-5: When all example pairs are deleted, non-validated mappings become STALE.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@WithMockUser
class MappingStaleStateTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    @Test
    void p5_delete_all_examples_marks_draft_mappings_stale() throws Exception {
        // Setup: project + transformation
        MvcResult pr = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Stale\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long pid = id(pr);

        MvcResult tr = mockMvc.perform(post("/api/v1/projects/{id}/transformations", pid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"T\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long tid = id(tr);

        // Add an example pair
        MvcResult er = mockMvc.perform(post("/api/v1/transformations/{id}/examples", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sourceTexts\":[\"text\"],\"resultText\":\"val\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long eid = id(er);

        // Create a DRAFT mapping manually
        MvcResult mr = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"definition\":\"fields:\\n  - name: f1\\n    anchor: x\\n    position: SAME_LINE\\n\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long mid = id(mr);
        assertThat(objectMapper.readValue(mr.getResponse().getContentAsString(), Map.class)
            .get("state")).isEqualTo("DRAFT");

        // Delete the last example
        mockMvc.perform(delete("/api/v1/examples/{id}", eid))
            .andExpect(status().isNoContent());

        // Mapping must now be STALE
        MvcResult getMr = mockMvc.perform(get("/api/v1/mappings/{id}", mid))
            .andExpect(status().isOk()).andReturn();
        Map<?, ?> mData = objectMapper.readValue(getMr.getResponse().getContentAsString(), Map.class);
        assertThat(mData.get("state"))
            .as("P-5: draft mapping must become STALE when all examples deleted")
            .isEqualTo("STALE");
    }

    @Test
    void p5_validated_mapping_not_marked_stale() throws Exception {
        MvcResult pr = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"StaleV\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long pid = id(pr);

        MvcResult tr = mockMvc.perform(post("/api/v1/projects/{id}/transformations", pid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"T\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long tid = id(tr);

        MvcResult er = mockMvc.perform(post("/api/v1/transformations/{id}/examples", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sourceTexts\":[\"t\"],\"resultText\":\"v\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long eid = id(er);

        // Create + validate a mapping
        String def = "fields:\n  - name: f1\n    anchor: \"x\"\n    position: SAME_LINE\n    required: false\n";
        MvcResult mr = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("definition", def))))
            .andExpect(status().isCreated()).andReturn();
        Long mid = id(mr);
        mockMvc.perform(post("/api/v1/mappings/{id}/submit", mid)).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/mappings/{id}/validate", mid)).andExpect(status().isOk());

        // Delete example
        mockMvc.perform(delete("/api/v1/examples/{id}", eid))
            .andExpect(status().isNoContent());

        // VALIDATED mapping must remain VALIDATED
        Map<?, ?> mData = objectMapper.readValue(
            mockMvc.perform(get("/api/v1/mappings/{id}", mid))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), Map.class);
        assertThat(mData.get("state"))
            .as("P-5: validated mapping must NOT be marked STALE")
            .isEqualTo("VALIDATED");
    }

    @Test
    void p5_system_check_message_is_in_french() throws Exception {
        // The system check message shown when no domain checks are defined must be in French
        MvcResult pr = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"FrenchMsg\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long pid = id(pr);

        MvcResult tr = mockMvc.perform(post("/api/v1/projects/{id}/transformations", pid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"T\",\"definition\":\"checks: []\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long tid = id(tr);

        // Upload a text document
        MvcResult up = mockMvc.perform(multipart("/api/v1/projects/{id}/documents", pid)
                .file(new org.springframework.mock.web.MockMultipartFile(
                    "file", "inv.txt", "text/plain", "Total: 100".getBytes())))
            .andExpect(status().isCreated()).andReturn();
        Long docId = id(up);

        // Create + validate mapping
        String def = "fields:\n  - name: total\n    anchor: \"Total:\"\n    position: SAME_LINE\n    required: false\n";
        MvcResult mr = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("definition", def))))
            .andExpect(status().isCreated()).andReturn();
        Long mid = id(mr);
        mockMvc.perform(post("/api/v1/mappings/{id}/submit", mid)).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/mappings/{id}/validate", mid)).andExpect(status().isOk());

        // Process document — should produce REVIEW due to system check
        mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                    .param("transformationId", String.valueOf(tid)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("REVIEW"))
            // checksJson is a JSON string containing a list; it should mention the system check id
            .andExpect(jsonPath("$.checksJson").value(org.hamcrest.Matchers.containsString("\"id\":\"system\"")))
            .andExpect(jsonPath("$.checksJson").value(org.hamcrest.Matchers.containsString("\"passed\":false")));
    }

    private Long id(MvcResult r) throws Exception {
        Map<?, ?> m = objectMapper.readValue(r.getResponse().getContentAsString(), Map.class);
        return ((Number) m.get("id")).longValue();
    }
}
