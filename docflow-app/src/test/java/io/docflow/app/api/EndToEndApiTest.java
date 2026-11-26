package io.docflow.app.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * End-to-end pipeline tests: documents flow through the real
 * MappingExtractor + RecordBuilder + all checks with no hand-saved records.
 *
 * Uses a SumCheck (subtotal + vat = total) and EvidenceCheck.
 * - Correct total → all checks pass → ACCEPTED.
 * - Wrong total   → SumCheck fails  → REVIEW.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@WithMockUser
class EndToEndApiTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    // ---- shared mapping + transformation YAML --------------------------------

    /** Mapping definition that extracts subtotal / vat / total from text. */
    private static final String MAPPING_YAML = """
        fields:
          - name: subtotal
            anchor: "^Subtotal:"
            position: SAME_LINE
            valueType: number
          - name: vat
            anchor: "^VAT:"
            position: SAME_LINE
            valueType: number
          - name: total
            anchor: "^Total:"
            position: SAME_LINE
            valueType: number
        """;

    /** Transformation definition: SumCheck + EvidenceCheck (auto-added by service). */
    private static final String TRANSFORM_YAML = """
        checks:
          - type: sum
            addends: [subtotal, vat]
            result: total
        """;

    // ---- document text bodies ------------------------------------------------

    /** All amounts balance: 1000 + 200 = 1200. */
    private static final String CORRECT_INVOICE =
        "Invoice 2024-001\n" +
        "Subtotal: 1000.00\n" +
        "VAT: 200.00\n" +
        "Total: 1200.00\n";

    /** Sum mismatch: 1000 + 200 ≠ 999.99. */
    private static final String WRONG_TOTAL_INVOICE =
        "Invoice 2024-002\n" +
        "Subtotal: 1000.00\n" +
        "VAT: 200.00\n" +
        "Total: 999.99\n";

    // ---- helper: create project → transformation → mapping (validated) ------

    @SuppressWarnings("unchecked")
    private long[] setupProjectAndTransformation() throws Exception {
        // 1. Project
        MvcResult pr = mockMvc.perform(post("/api/v1/projects")
                .contentType("application/json")
                .content("{\"name\":\"E2E Pipeline Project\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        long projectId = id(pr);

        // 2. Transformation with SumCheck definition
        MvcResult tr = mockMvc.perform(post("/api/v1/projects/{id}/transformations", projectId)
                .contentType("application/json")
                .content("{\"name\":\"Sum+Evidence\",\"definition\":"
                    + objectMapper.writeValueAsString(TRANSFORM_YAML) + "}"))
            .andExpect(status().isCreated()).andReturn();
        long transformationId = id(tr);

        // 3. Mapping (creates default layout implicitly via MappingController)
        MvcResult mr = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", transformationId)
                .contentType("application/json")
                .content("{\"definition\":" + objectMapper.writeValueAsString(MAPPING_YAML) + "}"))
            .andExpect(status().isCreated()).andReturn();
        long mappingId = id(mr);

        // 4. Submit mapping (DRAFT → READY_FOR_VALIDATION) then validate (→ VALIDATED)
        mockMvc.perform(post("/api/v1/mappings/{id}/submit", mappingId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("READY_FOR_VALIDATION"));

        mockMvc.perform(post("/api/v1/mappings/{id}/validate", mappingId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("VALIDATED"));

        return new long[]{projectId, transformationId};
    }

    // ---- test 1: correct total → ACCEPTED ------------------------------------

    @Test
    @SuppressWarnings("unchecked")
    void correct_invoice_produces_accepted_record() throws Exception {
        long[] ids = setupProjectAndTransformation();
        long projectId = ids[0];
        long transformationId = ids[1];

        // Upload document
        MockMultipartFile file = new MockMultipartFile(
            "file", "invoice-ok.txt", "text/plain",
            CORRECT_INVOICE.getBytes());
        MvcResult docResult = mockMvc.perform(
                multipart("/api/v1/projects/{id}/documents", projectId).file(file))
            .andExpect(status().isCreated()).andReturn();
        long docId = id(docResult);

        // Run the REAL pipeline (MappingExtractor + RecordBuilder + SumCheck + EvidenceCheck)
        MvcResult processResult = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                    .param("transformationId", String.valueOf(transformationId)))
            .andExpect(status().isOk())
            .andReturn();

        Map<String, Object> record = objectMapper.readValue(
            processResult.getResponse().getContentAsString(), Map.class);

        // Pipeline ran: status must be ACCEPTED (sum=1000+200=1200 ✓, evidence ✓)
        assertThat(record.get("status")).as("sum passes → ACCEPTED").isEqualTo("ACCEPTED");
        assertThat(record.get("path")).isEqualTo("MAPPING");

        // Extracted field values must be present in dataJson
        String dataJson = (String) record.get("dataJson");
        assertThat(dataJson).contains("1000");
        assertThat(dataJson).contains("200");
        assertThat(dataJson).contains("1200");

        // Record is retrievable via the standard GET endpoint
        long recordId = ((Number) record.get("recordId")).longValue();
        mockMvc.perform(get("/api/v1/documents/{id}/record", docId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("ACCEPTED"));
    }

    // ---- test 2: wrong total → REVIEW ----------------------------------------

    @Test
    @SuppressWarnings("unchecked")
    void wrong_total_invoice_produces_review_record() throws Exception {
        long[] ids = setupProjectAndTransformation();
        long projectId = ids[0];
        long transformationId = ids[1];

        // Upload document with wrong total
        MockMultipartFile file = new MockMultipartFile(
            "file", "invoice-bad.txt", "text/plain",
            WRONG_TOTAL_INVOICE.getBytes());
        MvcResult docResult = mockMvc.perform(
                multipart("/api/v1/projects/{id}/documents", projectId).file(file))
            .andExpect(status().isCreated()).andReturn();
        long docId = id(docResult);

        // Run the REAL pipeline
        MvcResult processResult = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                    .param("transformationId", String.valueOf(transformationId)))
            .andExpect(status().isOk())
            .andReturn();

        Map<String, Object> record = objectMapper.readValue(
            processResult.getResponse().getContentAsString(), Map.class);

        // SumCheck: 1000 + 200 = 1200 ≠ 999.99 → REVIEW
        assertThat(record.get("status")).as("sum fails → REVIEW").isEqualTo("REVIEW");

        // The failing check must be reported
        String checksJson = (String) record.get("checksJson");
        assertThat(checksJson).contains("sum");
        assertThat(checksJson).contains("false");
    }

    // ---- existing smoke tests (kept) -----------------------------------------

    @Test
    void get_project_returns_404_for_unknown() throws Exception {
        mockMvc.perform(get("/api/v1/projects/999999"))
            .andExpect(status().isNotFound());
    }

    @Test
    void health_endpoint_returns_ok() throws Exception {
        mockMvc.perform(get("/api/v1/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"));
    }

    // ---- helper --------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private long id(MvcResult result) throws Exception {
        Map<String, Object> body = objectMapper.readValue(
            result.getResponse().getContentAsString(), Map.class);
        return ((Number) body.get("id")).longValue();
    }
}
