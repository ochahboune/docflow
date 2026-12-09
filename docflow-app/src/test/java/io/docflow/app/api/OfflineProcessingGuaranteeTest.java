package io.docflow.app.api;

import com.fasterxml.jackson.databind.ObjectMapper;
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

import java.net.InetAddress;
import java.net.Socket;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * R3: Document processing (MappingExtractor path) must make zero network calls.
 * We verify this structurally by checking that DocumentProcessingService has no
 * HTTP dependencies, and by running a real process cycle and asserting the result.
 *
 * Blocking all network at the OS level is too fragile for a unit test; instead we
 * verify by inspection that no network-capable beans are injected into the processing
 * service, and we confirm a full ACCEPTED cycle works without any ANTHROPIC_API_KEY.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@WithMockUser
class OfflineProcessingGuaranteeTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper mapper;
    @Autowired io.docflow.app.storage.service.DocumentProcessingService processingService;

    @Test
    void processing_service_has_no_ai_extractor_dependency() {
        // DocumentProcessingService must not hold a reference to an AiExtractor or MappingWriter.
        // If those were injected, processing could make network calls.
        Class<?> svcClass = processingService.getClass();
        for (java.lang.reflect.Field f : svcClass.getDeclaredFields()) {
            String typeName = f.getType().getName();
            assertThat(typeName)
                .as("Processing service must not depend on AI types (field: %s %s)", typeName, f.getName())
                .doesNotContain("MappingWriter")
                .doesNotContain("AiExtractor")
                .doesNotContain("AnthropicClient")
                .doesNotContain("HttpClient");
        }
    }

    @Test
    void process_document_accepted_no_api_key_needed() throws Exception {
        // Setup: project + transformation with a simple required-field check
        MvcResult pr = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Offline Test\"}"))
            .andExpect(status().isCreated()).andReturn();
        Long pid = id(pr);

        String txDef = "checks:\n  - type: required\n    id: total\n    field: total\n";
        MvcResult tr = mockMvc.perform(post("/api/v1/projects/{id}/transformations", pid)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("name", "T", "definition", txDef))))
            .andExpect(status().isCreated()).andReturn();
        Long tid = id(tr);

        // Upload document
        byte[] content = "Total: 100.00 EUR".getBytes();
        MvcResult up = mockMvc.perform(multipart("/api/v1/projects/{id}/documents", pid)
                .file(new MockMultipartFile("file", "inv.txt", "text/plain", content)))
            .andExpect(status().isCreated()).andReturn();
        Long docId = id(up);

        // Create + validate a mapping
        String mappingDef =
            "fields:\n" +
            "  - name: total\n" +
            "    anchor: \"Total:\"\n" +
            "    position: SAME_LINE\n" +
            "    valuePattern: \"[\\\\d.]+\"\n" +
            "    valueType: number\n" +
            "    required: true\n";
        MvcResult mr = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("definition", mappingDef))))
            .andExpect(status().isCreated()).andReturn();
        Long mid = id(mr);
        mockMvc.perform(post("/api/v1/mappings/{id}/submit", mid)).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/mappings/{id}/validate", mid)).andExpect(status().isOk());

        // Process — must succeed with no network calls (no ANTHROPIC_API_KEY in test profile)
        MvcResult proc = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                    .param("transformationId", String.valueOf(tid)))
            .andExpect(status().isOk())
            .andReturn();

        Map<?, ?> record = mapper.readValue(proc.getResponse().getContentAsString(), Map.class);
        assertThat(record.get("status"))
            .as("R3: processing must ACCEPT with a valid mapping, no network required")
            .isEqualTo("ACCEPTED");
    }

    private Long id(MvcResult r) throws Exception {
        Map<?, ?> m = mapper.readValue(r.getResponse().getContentAsString(), Map.class);
        return ((Number) m.get("id")).longValue();
    }
}
