package io.docflow.app.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.app.storage.entity.DocumentEntity;
import io.docflow.app.storage.entity.ProjectEntity;
import io.docflow.app.storage.entity.RecordEntity;
import io.docflow.app.storage.entity.WorkspaceEntity;
import io.docflow.app.storage.repository.DocumentRepository;
import io.docflow.app.storage.repository.ProjectRepository;
import io.docflow.app.storage.repository.RecordRepository;
import io.docflow.app.storage.repository.WorkspaceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@WithMockUser
class RecordApiTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired WorkspaceRepository workspaceRepository;
    @Autowired ProjectRepository projectRepository;
    @Autowired DocumentRepository documentRepository;
    @Autowired RecordRepository recordRepository;

    private Long documentId;
    private Long recordId;

    @BeforeEach
    void setUp() {
        WorkspaceEntity ws = workspaceRepository.findAll().get(0);

        ProjectEntity project = new ProjectEntity();
        project.setWorkspace(ws);
        project.setName("RecordTest");
        project.setCloudPolicy("local");
        project.setCreatedAt(LocalDateTime.now());
        project.setUpdatedAt(LocalDateTime.now());
        project = projectRepository.save(project);

        DocumentEntity doc = new DocumentEntity();
        doc.setProject(project);
        doc.setFileHash("abc123");
        doc.setFileName("test.pdf");
        doc.setStatus("PENDING");
        doc.setCreatedAt(LocalDateTime.now());
        doc = documentRepository.save(doc);
        documentId = doc.getId();

        RecordEntity record = new RecordEntity();
        record.setDocument(doc);
        record.setStatus("REVIEW");
        record.setDataJson("{\"vendor\":\"ACME\"}");
        record.setChecksJson("[]");
        record.setPath("AI");
        record.setCreatedAt(LocalDateTime.now());
        record = recordRepository.save(record);
        recordId = record.getId();
    }

    @Test
    void get_record_for_document() throws Exception {
        mockMvc.perform(get("/api/v1/documents/{id}/record", documentId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("REVIEW"))
            .andExpect(jsonPath("$.path").value("AI"));
    }

    @Test
    void approve_record_sets_status_accepted() throws Exception {
        mockMvc.perform(post("/api/v1/records/{id}/approve", recordId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("ACCEPTED"));
    }

    @Test
    void reject_record_sets_status_rejected() throws Exception {
        mockMvc.perform(post("/api/v1/records/{id}/reject", recordId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("REJECTED"));
    }

    @Test
    void patch_record_corrections() throws Exception {
        mockMvc.perform(patch("/api/v1/records/{id}", recordId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"corrections\":{\"vendor\":\"CORRECTED\"}}"))
            .andExpect(status().isOk());

        // Reload from DB and verify the correction was actually persisted
        RecordEntity reloaded = recordRepository.findById(recordId).orElseThrow();
        assertThat(reloaded.getDataJson())
                .as("correction must be persisted in data_json")
                .contains("CORRECTED")
                .doesNotContain("ACME");
    }

    @Test
    void get_record_for_nonexistent_document_returns_404() throws Exception {
        mockMvc.perform(get("/api/v1/documents/99999/record"))
            .andExpect(status().isNotFound());
    }
}
