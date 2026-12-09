package io.docflow.app.api;

import io.docflow.app.legacy.api.MappingController;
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
 * P-1: Example pairs must be persisted to DB and re-hydrated on reload.
 *
 * P1-A: POST example with sourceTexts/resultText → GET returns all fields
 * P1-B: POST then GET /transformations/{id}/examples returns stored pair (reload simulation)
 * P1-C: DELETE removes pair; GET /transformations/{id}/examples returns empty list
 * P1-D: generateMappingFromDocs reads from DB (409 when no stored examples)
 * P1-E: normalizeValue handles European amount format in scoring
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@WithMockUser
class ExamplePersistenceTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    private Long createProject() throws Exception {
        MvcResult r = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"P\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        return id(r);
    }

    private Long createTransformation(Long pid) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/v1/projects/{id}/transformations", pid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"T\"}"))
            .andExpect(status().isCreated()).andReturn();
        return id(r);
    }

    // P1-A: POST with new fields → GET returns them
    @Test
    void p1a_post_example_with_source_result_texts_persists_all_fields() throws Exception {
        Long tid = createTransformation(createProject());

        Map<String, Object> payload = Map.of(
            "sourceTexts",    List.of("Source text A", "Source text B"),
            "resultText",     "Result text",
            "sourceFileNames", List.of("source1.pdf", "source2.pdf"),
            "resultFileName", "result.pdf"
        );

        MvcResult cr = mockMvc.perform(post("/api/v1/transformations/{id}/examples", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(payload)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.sourceTextsJson").isNotEmpty())
            .andExpect(jsonPath("$.resultText").value("Result text"))
            .andExpect(jsonPath("$.resultFileName").value("result.pdf"))
            .andReturn();

        Long eid = id(cr);
        String sourceTextsJson = (String) objectMapper.readValue(
            cr.getResponse().getContentAsString(), Map.class).get("sourceTextsJson");
        List<?> parsed = objectMapper.readValue(sourceTextsJson, List.class);
        assertThat(parsed).hasSize(2);
        assertThat(parsed.get(0)).isEqualTo("Source text A");
        assertThat(parsed.get(1)).isEqualTo("Source text B");

        // Verify GET by ID returns same data
        mockMvc.perform(get("/api/v1/examples/{id}", eid))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.resultText").value("Result text"))
            .andExpect(jsonPath("$.resultFileName").value("result.pdf"));
    }

    // P1-B: GET /transformations/{id}/examples returns stored pairs (reload simulation)
    @Test
    void p1b_stored_examples_returned_on_reload() throws Exception {
        Long tid = createTransformation(createProject());

        Map<String, Object> payload = Map.of(
            "sourceTexts",    List.of("Invoice text with Factuurnummer: 12345"),
            "resultText",     "12345",
            "resultFileName", "result.txt"
        );

        mockMvc.perform(post("/api/v1/transformations/{id}/examples", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(payload)))
            .andExpect(status().isCreated());

        // Simulate reload — GET all examples for this transformation
        MvcResult list = mockMvc.perform(get("/api/v1/transformations/{id}/examples", tid))
            .andExpect(status().isOk())
            .andReturn();

        List<?> examples = objectMapper.readValue(list.getResponse().getContentAsString(), List.class);
        assertThat(examples).as("P1-B: examples must be non-empty after reload").hasSize(1);
        Map<?, ?> ex = (Map<?, ?>) examples.get(0);
        assertThat(ex.get("resultText")).isEqualTo("12345");
        assertThat(ex.get("resultFileName")).isEqualTo("result.txt");
        String srcJson = (String) ex.get("sourceTextsJson");
        assertThat(srcJson).as("sourceTextsJson must be stored").isNotBlank();
    }

    // P1-C: DELETE removes the example
    @Test
    void p1c_delete_example_clears_pair() throws Exception {
        Long tid = createTransformation(createProject());

        MvcResult cr = mockMvc.perform(post("/api/v1/transformations/{id}/examples", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sourceTexts\":[\"text\"],\"resultText\":\"val\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long eid = id(cr);

        mockMvc.perform(delete("/api/v1/examples/{id}", eid))
            .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/transformations/{id}/examples", tid))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").isEmpty());
    }

    // P1-D: generateMappingFromDocs returns 409 when no stored examples
    @Test
    void p1d_generate_from_docs_requires_stored_examples() throws Exception {
        Long tid = createTransformation(createProject());

        mockMvc.perform(post("/api/v1/transformations/{id}/generate-mapping-from-docs", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error").value(
                org.hamcrest.Matchers.containsString("Aucune paire")));
    }

    // P1-E: European amount normalisation in scoring
    @Test
    void p1e_european_amount_normalises_correctly_in_scoring() {
        MappingController ctrl = new MappingController(null, null, null, null);
        // We test normalizeValue via a package-visible call (same package)
        // European format "4.053,67" == Anglo "4053.67" after normalization
        assertThat(ctrl.normalizeValue("4.053,67")).isEqualTo(ctrl.normalizeValue("4053.67"));
        assertThat(ctrl.normalizeValue("851,27")).isEqualTo(ctrl.normalizeValue("851.27"));
        assertThat(ctrl.normalizeValue("4.904,94")).isEqualTo(ctrl.normalizeValue("4904.94"));
        // Strings unchanged
        assertThat(ctrl.normalizeValue("factuurnummer")).isEqualTo("factuurnummer");
        // Integer unchanged
        assertThat(ctrl.normalizeValue("12345")).isEqualTo("12345");
    }

    // Legacy: existing documentPath/expectedJson fields still work
    @Test
    void p1_legacy_documentpath_expectedjson_still_accepted() throws Exception {
        Long tid = createTransformation(createProject());

        mockMvc.perform(post("/api/v1/transformations/{id}/examples", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"documentPath\":\"/docs/inv.pdf\",\"expectedJson\":\"{\\\"total\\\":100}\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.documentPath").value("/docs/inv.pdf"))
            .andExpect(jsonPath("$.expectedJson").value("{\"total\":100}"));
    }

    private Long id(MvcResult r) throws Exception {
        Map<?, ?> m = objectMapper.readValue(r.getResponse().getContentAsString(), Map.class);
        return ((Number) m.get("id")).longValue();
    }
}
