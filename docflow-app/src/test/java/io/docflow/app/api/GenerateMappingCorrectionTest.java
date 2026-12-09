package io.docflow.app.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.app.legacy.api.MappingController;
import io.docflow.core.legacy.ai.MappingWriter;
import io.docflow.core.mapping.MappingDefinition;
import io.docflow.core.mapping.MappingField;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tests the validation-and-correction loop inside MappingController.generateMapping().
 *
 * <p>After Claude generates an initial mapping, the controller tests it against the
 * real (un-anonymised) examples. Fields that do not extract correctly trigger a
 * {@link MappingWriter#refine} call. After {@link MappingController#MAX_CORRECTION_ROUNDS}
 * failed rounds the mapping is saved with state {@code NEEDS_AI}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@WithMockUser
class GenerateMappingCorrectionTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    /** Injected by ClaudeConfig — replaced by Mockito mock in this test context. */
    @MockBean
    MappingWriter mappingWriter;

    private Long transformationId;

    // A minimal request body: one example with anchor "^Vendor:" that the correct mapping uses
    private static final String EXAMPLE_TEXT  = "Vendor: ACME Corp\n";
    private static final String EXAMPLE_FIELD = "vendor";
    private static final String EXAMPLE_VALUE = "ACME Corp";

    @BeforeEach
    void setUp() throws Exception {
        MvcResult rp = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"CorrectionTest\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        long pid = id(rp);

        MvcResult rt = mockMvc.perform(post("/api/v1/projects/{id}/transformations", pid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"T\"}"))
            .andExpect(status().isCreated()).andReturn();
        transformationId = id(rt);
    }

    /**
     * When the generated mapping fails to extract every example and both correction
     * rounds also fail, the saved mapping must have state {@code NEEDS_AI}.
     * {@link MappingWriter#refine} must be called exactly {@value MappingController#MAX_CORRECTION_ROUNDS} times.
     */
    @Test
    void mapping_saved_as_needs_ai_after_max_correction_rounds() throws Exception {
        MappingDefinition wrongMapping = mappingWithAnchor("^Nonexistent:");

        when(mappingWriter.generate(anyList(), any())).thenReturn(wrongMapping);
        when(mappingWriter.refine(any(), anyList(), anyList(), any())).thenReturn(wrongMapping);

        MvcResult result = mockMvc.perform(post("/api/v1/transformations/{id}/generate-mapping",
                        transformationId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody()))
            .andExpect(status().isCreated())
            .andReturn();

        Map<?, ?> resp = objectMapper.readValue(result.getResponse().getContentAsString(), Map.class);
        assertThat(resp.get("state"))
            .as("state must be NEEDS_AI when all correction rounds fail")
            .isEqualTo("NEEDS_AI");
        assertThat(((Number) resp.get("correctionRounds")).intValue())
            .as("exactly MAX_CORRECTION_ROUNDS rounds must have been attempted")
            .isEqualTo(MappingController.MAX_CORRECTION_ROUNDS);

        // refine() must have been called exactly MAX_CORRECTION_ROUNDS times
        verify(mappingWriter, times(MappingController.MAX_CORRECTION_ROUNDS))
            .refine(any(), anyList(), anyList(), any());
    }

    /**
     * When the first correction round succeeds the mapping is saved as {@code DRAFT},
     * and {@link MappingWriter#refine} is called only once.
     */
    @Test
    void mapping_saved_as_draft_after_successful_first_correction() throws Exception {
        MappingDefinition wrongMapping   = mappingWithAnchor("^Nonexistent:");
        MappingDefinition correctMapping = mappingWithAnchor("^Vendor:");

        when(mappingWriter.generate(anyList(), any())).thenReturn(wrongMapping);
        when(mappingWriter.refine(any(), anyList(), anyList(), any())).thenReturn(correctMapping);

        MvcResult result = mockMvc.perform(post("/api/v1/transformations/{id}/generate-mapping",
                        transformationId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody()))
            .andExpect(status().isCreated())
            .andReturn();

        Map<?, ?> resp = objectMapper.readValue(result.getResponse().getContentAsString(), Map.class);
        assertThat(resp.get("state"))
            .as("state must be DRAFT when correction succeeds")
            .isEqualTo("DRAFT");
        assertThat(((Number) resp.get("correctionRounds")).intValue())
            .as("exactly one correction round was needed")
            .isEqualTo(1);

        @SuppressWarnings("unchecked")
        List<String> failing = (List<String>) resp.get("failingFields");
        assertThat(failing).as("no failing fields after successful correction").isEmpty();

        // refine() must have been called exactly once
        verify(mappingWriter, times(1)).refine(any(), anyList(), anyList(), any());
    }

    /**
     * The failing-field names are forwarded to the first refine() call so Claude
     * knows which fields to fix.
     */
    @Test
    void refine_receives_the_failing_field_names() throws Exception {
        MappingDefinition wrong = mappingWithAnchor("^Nonexistent:");
        when(mappingWriter.generate(anyList(), any())).thenReturn(wrong);
        when(mappingWriter.refine(any(), anyList(), anyList(), any())).thenReturn(wrong);

        mockMvc.perform(post("/api/v1/transformations/{id}/generate-mapping", transformationId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody()))
            .andExpect(status().isCreated());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
        verify(mappingWriter, atLeastOnce()).refine(any(), captor.capture(), anyList(), any());
        assertThat(captor.getValue()).contains(EXAMPLE_FIELD);
    }

    // ---- helpers ----

    private MappingDefinition mappingWithAnchor(String anchor) {
        MappingField f = new MappingField(
            EXAMPLE_FIELD, anchor, MappingField.PositionRule.SAME_LINE, null, "string", false);
        return new MappingDefinition(null, null, List.of(f), Map.of());
    }

    private String requestBody() throws Exception {
        Map<String, Object> example = Map.of(
            "text", EXAMPLE_TEXT,
            "expected", Map.of(EXAMPLE_FIELD, EXAMPLE_VALUE)
        );
        return objectMapper.writeValueAsString(Map.of("examples", List.of(example)));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> json(MvcResult r) throws Exception {
        return objectMapper.readValue(r.getResponse().getContentAsString(), Map.class);
    }

    private long id(MvcResult r) throws Exception {
        return ((Number) json(r).get("id")).longValue();
    }
}
