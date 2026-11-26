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

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@WithMockUser
class DocumentApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private Long createProject(String name) throws Exception {
        String body = String.format("""
                {"name":"%s","cloudPolicy":"local"}
                """, name);
        MvcResult result = mockMvc.perform(post("/api/v1/projects")
                .contentType(APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andReturn();
        Map<?, ?> created = objectMapper.readValue(result.getResponse().getContentAsString(), Map.class);
        return ((Number) created.get("id")).longValue();
    }

    @Test
    void upload_document_returns_201() throws Exception {
        Long projectId = createProject("DocUploadProject");

        mockMvc.perform(multipart("/api/v1/projects/{id}/documents", projectId)
                .file(new MockMultipartFile("file", "test.pdf", "application/pdf", "hello pdf".getBytes()))
                .with(user("admin")))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.fileName").value("test.pdf"))
            .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void list_documents_for_project() throws Exception {
        Long projectId = createProject("DocListProject");

        mockMvc.perform(multipart("/api/v1/projects/{id}/documents", projectId)
                .file(new MockMultipartFile("file", "list.pdf", "application/pdf", "content".getBytes()))
                .with(user("admin")))
            .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/projects/{id}/documents", projectId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").isArray())
            .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void get_document_by_id() throws Exception {
        Long projectId = createProject("DocGetProject");

        MvcResult uploadResult = mockMvc.perform(multipart("/api/v1/projects/{id}/documents", projectId)
                .file(new MockMultipartFile("file", "get.pdf", "application/pdf", "data".getBytes()))
                .with(user("admin")))
            .andExpect(status().isCreated())
            .andReturn();

        Map<?, ?> uploaded = objectMapper.readValue(uploadResult.getResponse().getContentAsString(), Map.class);
        Long docId = ((Number) uploaded.get("id")).longValue();

        mockMvc.perform(get("/api/v1/documents/{id}", docId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.fileName").value("get.pdf"));
    }

    @Test
    void upload_to_nonexistent_project_returns_404() throws Exception {
        mockMvc.perform(multipart("/api/v1/projects/99999/documents")
                .file(new MockMultipartFile("file", "nope.pdf", "application/pdf", "data".getBytes()))
                .with(user("admin")))
            .andExpect(status().isNotFound());
    }

    @Test
    void get_nonexistent_document_returns_404() throws Exception {
        mockMvc.perform(get("/api/v1/documents/99999"))
            .andExpect(status().isNotFound());
    }
}
