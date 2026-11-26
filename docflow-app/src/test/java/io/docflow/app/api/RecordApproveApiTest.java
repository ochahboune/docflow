package io.docflow.app.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.app.storage.entity.*;
import io.docflow.app.storage.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Tests for the redesigned AR2 approve flow:
 * - Re-runs domain checks on corrected data before accepting.
 * - 409 if checks still fail (unless override requested).
 * - APPROVED_OVERRIDE with audit row when override is authorized.
 * - 400 for empty reason; 403 for operator without permission.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class RecordApproveApiTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired WorkspaceRepository workspaceRepository;
    @Autowired ProjectRepository projectRepository;
    @Autowired TransformationRepository transformationRepository;
    @Autowired DocumentRepository documentRepository;
    @Autowired RecordRepository recordRepository;
    @Autowired AuditEventRepository auditEventRepository;

    // -------------------------------------------------------------------------
    // Test 1: corrected record passes all checks → ACCEPTED (path=human-corrected)
    // -------------------------------------------------------------------------
    @Test
    @WithMockUser
    void approve_corrected_record_that_passes_checks_returns_accepted() throws Exception {
        long[] ids = setupSumCheckPipeline(false);
        long projectId = ids[0], transformationId = ids[1];

        // Upload document with correct totals
        MockMultipartFile file = new MockMultipartFile(
            "file", "correct.txt", "text/plain",
            "Invoice\nSubtotal: 1000.00\nVAT: 200.00\nTotal: 1200.00\n".getBytes());
        long docId = uploadDoc(projectId, file);

        MvcResult pr = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                    .param("transformationId", String.valueOf(transformationId)))
            .andExpect(status().isOk()).andReturn();

        Map<String, Object> record = json(pr);
        assertThat(record.get("status")).as("correct totals → ACCEPTED").isEqualTo("ACCEPTED");
        long recordId = ((Number) record.get("recordId")).longValue();

        // Set status back to REVIEW to test approval path
        RecordEntity rec = recordRepository.findById(recordId).orElseThrow();
        rec.setStatus("REVIEW");
        recordRepository.save(rec);

        mockMvc.perform(post("/api/v1/records/{id}/approve", recordId)
                .contentType(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("ACCEPTED"))
            .andExpect(jsonPath("$.path").value("human-corrected"));
    }

    // -------------------------------------------------------------------------
    // Test 2: record with still-failing checks, no override → 409 with failingChecks
    // -------------------------------------------------------------------------
    @Test
    @WithMockUser
    void approve_failing_record_without_override_returns_409() throws Exception {
        long[] ids = setupSumCheckPipeline(false);
        long projectId = ids[0], transformationId = ids[1];

        MockMultipartFile file = new MockMultipartFile(
            "file", "wrong.txt", "text/plain",
            "Invoice\nSubtotal: 1000.00\nVAT: 200.00\nTotal: 999.99\n".getBytes());
        long docId = uploadDoc(projectId, file);

        MvcResult pr = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                    .param("transformationId", String.valueOf(transformationId)))
            .andExpect(status().isOk()).andReturn();

        Map<String, Object> record = json(pr);
        assertThat(record.get("status")).as("wrong total → REVIEW").isEqualTo("REVIEW");
        long recordId = ((Number) record.get("recordId")).longValue();

        mockMvc.perform(post("/api/v1/records/{id}/approve", recordId)
                .contentType(MediaType.APPLICATION_JSON))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.failingChecks").isArray())
            .andExpect(jsonPath("$.failingChecks.length()").value(org.hamcrest.Matchers.greaterThan(0)));
    }

    // -------------------------------------------------------------------------
    // Test 3: override with reason + project.allowOverride=true → APPROVED_OVERRIDE + audit row
    // -------------------------------------------------------------------------
    @Test
    @WithMockUser
    void approve_with_override_and_reason_returns_approved_override_and_writes_audit() throws Exception {
        long[] ids = setupSumCheckPipeline(true); // allowOverride=true
        long projectId = ids[0], transformationId = ids[1];

        MockMultipartFile file = new MockMultipartFile(
            "file", "wrong2.txt", "text/plain",
            "Invoice\nSubtotal: 1000.00\nVAT: 200.00\nTotal: 999.99\n".getBytes());
        long docId = uploadDoc(projectId, file);

        MvcResult pr = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                    .param("transformationId", String.valueOf(transformationId)))
            .andExpect(status().isOk()).andReturn();

        long recordId = ((Number) json(pr).get("recordId")).longValue();

        mockMvc.perform(post("/api/v1/records/{id}/approve", recordId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"override\":true,\"reason\":\"Rounding accepted by manager\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("APPROVED_OVERRIDE"))
            .andExpect(jsonPath("$.overrideReason").value("Rounding accepted by manager"));

        List<AuditEventEntity> events = auditEventRepository.findAll();
        assertThat(events).as("audit row must be written for override")
            .anyMatch(e -> "RECORD_OVERRIDE_APPROVED".equals(e.getAction())
                       && recordId == e.getEntityId());
    }

    // -------------------------------------------------------------------------
    // Test 4: override=true but empty reason → 400
    // -------------------------------------------------------------------------
    @Test
    @WithMockUser
    void approve_with_override_empty_reason_returns_400() throws Exception {
        long recordId = createReviewRecord(false);

        mockMvc.perform(post("/api/v1/records/{id}/approve", recordId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"override\":true,\"reason\":\"\"}"))
            .andExpect(status().isBadRequest());
    }

    // -------------------------------------------------------------------------
    // Test 5: operator (non-admin) + project.allowOverride=false → 403
    // -------------------------------------------------------------------------
    @Test
    @WithMockUser
    void approve_override_operator_without_permission_returns_403() throws Exception {
        long recordId = createReviewRecord(false); // allowOverride=false

        mockMvc.perform(post("/api/v1/records/{id}/approve", recordId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"override\":true,\"reason\":\"Justified\"}"))
            .andExpect(status().isForbidden());
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private long[] setupSumCheckPipeline(boolean allowOverride) throws Exception {
        MvcResult pr = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"ApproveTest\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        long projectId = id(pr);

        if (allowOverride) {
            ProjectEntity p = projectRepository.findById(projectId).orElseThrow();
            p.setAllowOverride(true);
            projectRepository.save(p);
        }

        String transformDef = "checks:\n  - type: sum\n    addends: [subtotal, vat]\n    result: total\n";
        MvcResult tr = mockMvc.perform(post("/api/v1/projects/{id}/transformations", projectId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"SumCheck\",\"definition\":"
                    + objectMapper.writeValueAsString(transformDef) + "}"))
            .andExpect(status().isCreated()).andReturn();
        long transformationId = id(tr);

        String mappingDef = """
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
        MvcResult mr = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", transformationId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"definition\":" + objectMapper.writeValueAsString(mappingDef) + "}"))
            .andExpect(status().isCreated()).andReturn();
        long mappingId = id(mr);

        mockMvc.perform(post("/api/v1/mappings/{id}/submit", mappingId))
            .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/mappings/{id}/validate", mappingId))
            .andExpect(status().isOk());

        return new long[]{projectId, transformationId};
    }

    private long uploadDoc(long projectId, MockMultipartFile file) throws Exception {
        MvcResult r = mockMvc.perform(
                multipart("/api/v1/projects/{id}/documents", projectId).file(file))
            .andExpect(status().isCreated()).andReturn();
        return id(r);
    }

    /** Creates a minimal REVIEW record with a SumCheck-failing stored checksJson. */
    private long createReviewRecord(boolean allowOverride) {
        WorkspaceEntity ws = workspaceRepository.findAll().get(0);

        ProjectEntity project = new ProjectEntity();
        project.setWorkspace(ws);
        project.setName("OverrideTest");
        project.setCloudPolicy("local");
        project.setAllowOverride(allowOverride);
        project.setCreatedAt(LocalDateTime.now());
        project.setUpdatedAt(LocalDateTime.now());
        project = projectRepository.save(project);

        TransformationEntity t = new TransformationEntity();
        t.setProject(project);
        t.setName("SumCheck");
        t.setDefinition("checks:\n  - type: sum\n    addends: [subtotal, vat]\n    result: total\n");
        t.setCreatedAt(LocalDateTime.now());
        t.setUpdatedAt(LocalDateTime.now());
        t = transformationRepository.save(t);

        DocumentEntity doc = new DocumentEntity();
        doc.setProject(project);
        doc.setTransformation(t);
        doc.setFileHash("reviewhash");
        doc.setStatus("PROCESSED");
        doc.setCreatedAt(LocalDateTime.now());
        doc = documentRepository.save(doc);

        RecordEntity rec = new RecordEntity();
        rec.setDocument(doc);
        rec.setStatus("REVIEW");
        rec.setDataJson("{\"subtotal\":\"1000.00\",\"vat\":\"200.00\",\"total\":\"999.99\"}");
        rec.setChecksJson("[{\"id\":\"sum\",\"passed\":false,\"message\":\"sum mismatch\"}]");
        rec.setPath("MAPPING");
        rec.setCreatedAt(LocalDateTime.now());
        return recordRepository.save(rec).getId();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> json(MvcResult result) throws Exception {
        return objectMapper.readValue(result.getResponse().getContentAsString(), Map.class);
    }

    private long id(MvcResult result) throws Exception {
        return ((Number) json(result).get("id")).longValue();
    }
}
