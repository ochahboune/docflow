package io.docflow.app.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.app.storage.entity.DocumentEntity;
import io.docflow.app.storage.entity.ProjectEntity;
import io.docflow.app.storage.entity.RecordEntity;
import io.docflow.app.storage.entity.TransformationEntity;
import io.docflow.app.storage.entity.WorkspaceEntity;
import io.docflow.app.storage.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@WithMockUser
class ExportApiTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired WorkspaceRepository workspaceRepository;
    @Autowired ProjectRepository projectRepository;
    @Autowired TransformationRepository transformationRepository;
    @Autowired DocumentRepository documentRepository;
    @Autowired RecordRepository recordRepository;

    private Long projectId;
    private Long transformationId;

    @BeforeEach
    void setUp() {
        WorkspaceEntity ws = workspaceRepository.findAll().get(0);

        ProjectEntity project = new ProjectEntity();
        project.setWorkspace(ws);
        project.setName("ExportTest");
        project.setCloudPolicy("local");
        project.setCreatedAt(LocalDateTime.now());
        project.setUpdatedAt(LocalDateTime.now());
        project = projectRepository.save(project);
        projectId = project.getId();

        TransformationEntity t = new TransformationEntity();
        t.setProject(project);
        t.setName("InvoiceT");
        t.setCreatedAt(LocalDateTime.now());
        t.setUpdatedAt(LocalDateTime.now());
        t = transformationRepository.save(t);
        transformationId = t.getId();

        DocumentEntity doc = new DocumentEntity();
        doc.setProject(project);
        doc.setTransformation(t);
        doc.setFileHash("hash1");
        doc.setStatus("DONE");
        doc.setCreatedAt(LocalDateTime.now());
        doc = documentRepository.save(doc);

        RecordEntity rec = new RecordEntity();
        rec.setDocument(doc);
        rec.setStatus("ACCEPTED");
        rec.setDataJson("{\"vendor\":\"ACME\",\"total\":1200}");
        rec.setPath("AI");
        rec.setCreatedAt(LocalDateTime.now());
        recordRepository.save(rec);
    }

    @Test
    void export_project_as_json() throws Exception {
        byte[] body = mockMvc.perform(get("/api/v1/projects/{id}/export", projectId)
                .param("format", "json"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "application/json"))
            .andReturn().getResponse().getContentAsByteArray();

        assertThat(body).isNotEmpty();
        String json = new String(body);
        assertThat(json).contains("ACME");
    }

    @Test
    void export_project_as_csv() throws Exception {
        byte[] body = mockMvc.perform(get("/api/v1/projects/{id}/export", projectId)
                .param("format", "csv"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "text/csv"))
            .andReturn().getResponse().getContentAsByteArray();

        assertThat(body).isNotEmpty();
        String csv = new String(body).trim();
        assertThat(csv).contains("vendor");
        assertThat(csv).contains("ACME");
    }

    @Test
    void export_transformation_as_json() throws Exception {
        mockMvc.perform(get("/api/v1/transformations/{id}/export", transformationId)
                .param("format", "json"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "application/json"));
    }

    @Test
    void export_unknown_format_returns_400() throws Exception {
        mockMvc.perform(get("/api/v1/projects/{id}/export", projectId)
                .param("format", "unknown_format"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void export_nonexistent_project_returns_404() throws Exception {
        mockMvc.perform(get("/api/v1/projects/99999/export")
                .param("format", "json"))
            .andExpect(status().isNotFound());
    }
}
