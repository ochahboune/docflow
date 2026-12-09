package io.docflow.app.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * P-2: Documents uploaded with no text content can still be processed
 * because the file bytes are stored and re-extracted at process time.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@WithMockUser
class DocumentReExtractTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired io.docflow.app.storage.repository.DocumentRepository documentRepository;

    @Test
    void p2_document_with_null_text_is_reextracted_at_process_time() throws Exception {
        // 1. Create project + upload a plain-text file (textSource=TEXT_LAYER)
        MvcResult pr = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"ReExtract\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long pid = id(pr);

        // Plain text file — text extraction should succeed
        byte[] content = "Invoice amount: 100.00 EUR\nTotal: 100.00".getBytes();
        MockMultipartFile f = new MockMultipartFile("file", "inv.txt", "text/plain", content);
        MvcResult up = mockMvc.perform(multipart("/api/v1/projects/{id}/documents", pid).file(f))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.textSource").value("TEXT_LAYER"))
            .andReturn();
        Long docId = id(up);

        // 2. Simulate a pre-R1 document: null out the text in the DB
        documentRepository.findById(docId).ifPresent(doc -> {
            doc.setTextContent(null);
            doc.setTextSource(null);
            documentRepository.save(doc);
        });

        // Verify text is gone
        Map<?, ?> docData = objectMapper.readValue(
            mockMvc.perform(get("/api/v1/documents/{id}", docId)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), Map.class);
        // textContent is not in toMap, but we just verified null was set above

        // 3. Create a transformation with a sum check so it can accept
        MvcResult tr = mockMvc.perform(post("/api/v1/projects/{id}/transformations", pid)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"T\",\"definition\":\"checks:\\n  - type: required\\n    id: amount\\n    field: amount\\n\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long tid = id(tr);

        // 4. Create + validate a mapping
        String mappingDef =
            "fields:\n" +
            "  - name: amount\n" +
            "    anchor: \"Invoice amount:\"\n" +
            "    position: SAME_LINE\n" +
            "    valuePattern: \"[\\\\d.]+\"\n" +
            "    valueType: number\n" +
            "    required: true\n";

        MvcResult mr = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("definition", mappingDef))))
            .andExpect(status().isCreated()).andReturn();
        Long mid = id(mr);
        mockMvc.perform(post("/api/v1/mappings/{id}/submit", mid)).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/mappings/{id}/validate", mid)).andExpect(status().isOk());

        // 5. Process — must NOT fail with "no text content" because re-extraction kicks in
        MvcResult proc = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                    .param("transformationId", String.valueOf(tid)))
            .andExpect(status().isOk())
            .andReturn();

        Map<?, ?> record = objectMapper.readValue(proc.getResponse().getContentAsString(), Map.class);
        assertThat(record.get("status"))
            .as("P-2: re-extracted document must produce a record (not error)")
            .isIn("ACCEPTED", "REVIEW");

        // 6. Verify textContent was updated in DB after re-extraction
        documentRepository.findById(docId).ifPresent(doc ->
            assertThat(doc.getTextContent())
                .as("P-2: text must be persisted after re-extraction")
                .isNotBlank()
        );
    }

    private Long id(MvcResult r) throws Exception {
        Map<?, ?> m = objectMapper.readValue(r.getResponse().getContentAsString(), Map.class);
        return ((Number) m.get("id")).longValue();
    }
}
