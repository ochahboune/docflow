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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@WithMockUser
class PackageApiTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired WorkspaceRepository workspaceRepository;
    @Autowired ProjectRepository projectRepository;
    @Autowired TransformationRepository transformationRepository;
    @Autowired DocumentRepository documentRepository;
    @Autowired RecordRepository recordRepository;

    private Long projectId;

    @BeforeEach
    void setUp() {
        WorkspaceEntity ws = workspaceRepository.findAll().get(0);

        ProjectEntity project = new ProjectEntity();
        project.setWorkspace(ws);
        project.setName("PackageTest");
        project.setCloudPolicy("local");
        project.setCreatedAt(LocalDateTime.now());
        project.setUpdatedAt(LocalDateTime.now());
        project = projectRepository.save(project);
        projectId = project.getId();

        TransformationEntity t = new TransformationEntity();
        t.setProject(project);
        t.setName("InvoiceTransformation");
        t.setDefinition("# YAML definition");
        t.setCreatedAt(LocalDateTime.now());
        t.setUpdatedAt(LocalDateTime.now());
        t = transformationRepository.save(t);

        DocumentEntity doc = new DocumentEntity();
        doc.setProject(project);
        doc.setFileHash("pkg_hash1");
        doc.setStatus("DONE");
        doc.setCreatedAt(LocalDateTime.now());
        doc = documentRepository.save(doc);

        RecordEntity rec = new RecordEntity();
        rec.setDocument(doc);
        rec.setStatus("ACCEPTED");
        rec.setDataJson("{\"total\":500}");
        rec.setChecksJson("[{\"id\":\"total_check\",\"passed\":true,\"message\":\"ok\"}]");
        rec.setPath("MAPPING");
        rec.setCreatedAt(LocalDateTime.now());
        recordRepository.save(rec);
    }

    @Test
    void download_package_returns_zip_with_manifest() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/projects/{id}/package", projectId))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "application/zip"))
            .andReturn();

        byte[] zipBytes = result.getResponse().getContentAsByteArray();
        assertThat(zipBytes).isNotEmpty();

        List<String> entries = new ArrayList<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entries.add(entry.getName());
                zis.closeEntry();
            }
        }
        assertThat(entries).contains("manifest.json");
        assertThat(entries).anyMatch(e -> e.startsWith("transformations/"));
        assertThat(entries).anyMatch(e -> e.startsWith("records/"));
    }

    @Test
    void import_package_creates_transformations() throws Exception {
        // First download the package
        byte[] zipBytes = mockMvc.perform(get("/api/v1/projects/{id}/package", projectId))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsByteArray();

        // Create a new target project
        MvcResult newProjectResult = mockMvc.perform(post("/api/v1/projects")
                .contentType("application/json")
                .content("{\"name\":\"ImportTarget\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long newProjectId = ((Number) objectMapper.readValue(
            newProjectResult.getResponse().getContentAsString(), Map.class).get("id")).longValue();

        // Import the package into the new project
        MockMultipartFile multipart = new MockMultipartFile(
            "file", "package.dfpkg", "application/zip", zipBytes);

        mockMvc.perform(multipart("/api/v1/projects/{id}/package", newProjectId)
                .file(multipart))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.imported").value(1));
    }

    @Test
    void download_package_404_for_nonexistent_project() throws Exception {
        mockMvc.perform(get("/api/v1/projects/99999/package"))
            .andExpect(status().isNotFound());
    }
}
