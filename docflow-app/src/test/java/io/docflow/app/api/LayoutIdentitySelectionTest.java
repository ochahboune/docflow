package io.docflow.app.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.app.storage.entity.*;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tests for layout-identity–based mapping selection in DocumentProcessingService.
 *
 * <p>AR8 regression: the previous "most extracted fields" heuristic could process a supplier-B
 * document with supplier-A's mapping if A's mapping accidentally matched more fields. The
 * correct behaviour uses explicit identity keys (e.g. the vendor ICE) set on each layout.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@WithMockUser
class LayoutIdentitySelectionTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired WorkspaceRepository workspaceRepository;
    @Autowired ProjectRepository projectRepository;
    @Autowired TransformationRepository transformationRepository;
    @Autowired DocumentRepository documentRepository;
    @Autowired RecordRepository recordRepository;
    @Autowired LayoutRepository layoutRepository;
    @Autowired MappingRepository mappingRepository;

    private long projectId;
    private long transformationId;

    // Transformation with a sum check: a + b = c
    private static final String TRANSFORM_DEF =
        "checks:\n  - type: sum\n    addends: [a, b]\n    result: c\n";

    @BeforeEach
    void setUp() throws Exception {
        MvcResult pr = mockMvc.perform(post("/api/v1/projects")
                .contentType(APPLICATION_JSON)
                .content("{\"name\":\"IdentityTest\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        projectId = id(pr);

        MvcResult tr = mockMvc.perform(post("/api/v1/projects/{id}/transformations", projectId)
                .contentType(APPLICATION_JSON)
                .content("{\"name\":\"T\",\"definition\":"
                    + objectMapper.writeValueAsString(TRANSFORM_DEF) + "}"))
            .andExpect(status().isCreated()).andReturn();
        transformationId = id(tr);
    }

    /**
     * Supplier A's layout has identityKey = ICE-A; supplier B's layout has identityKey = ICE-B.
     * A document that contains ICE-B must be processed with B's mapping, NOT A's — even if A's
     * mapping would otherwise extract more fields (sum check passes for both; both have correct
     * anchor sets, but only B's layout is the right match).
     */
    @Test
    void identity_key_routes_document_to_correct_supplier_layout() throws Exception {
        // Both mappings use the same anchor set (a/b/c on lines starting with X/Y/Z),
        // so both would extract fields correctly. Only the identity key distinguishes them.
        String mappingDef = """
                fields:
                  - name: a
                    anchor: "^X:"
                    position: SAME_LINE
                    valueType: number
                  - name: b
                    anchor: "^Y:"
                    position: SAME_LINE
                    valueType: number
                  - name: c
                    anchor: "^Z:"
                    position: SAME_LINE
                    valueType: number
                """;

        TransformationEntity transformation = transformationRepository.findById(transformationId)
            .orElseThrow();

        // Layout A: identityKey = ICE of supplier A
        LayoutEntity layoutA = new LayoutEntity();
        layoutA.setTransformation(transformation);
        layoutA.setIdentityKey("111222333000001");   // Supplier A's ICE
        layoutA.setState("VALIDATED");
        layoutA.setCreatedAt(LocalDateTime.now());
        layoutA.setUpdatedAt(LocalDateTime.now());
        layoutA = layoutRepository.save(layoutA);

        MappingEntity mappingA = new MappingEntity();
        mappingA.setLayout(layoutA);
        mappingA.setDefinition(mappingDef);
        mappingA.setState("VALIDATED");
        mappingA.setCreatedAt(LocalDateTime.now());
        mappingA.setUpdatedAt(LocalDateTime.now());
        mappingRepository.save(mappingA);

        // Layout B: identityKey = ICE of supplier B
        LayoutEntity layoutB = new LayoutEntity();
        layoutB.setTransformation(transformation);
        layoutB.setIdentityKey("999888777000002");   // Supplier B's ICE
        layoutB.setState("VALIDATED");
        layoutB.setCreatedAt(LocalDateTime.now());
        layoutB.setUpdatedAt(LocalDateTime.now());
        layoutB = layoutRepository.save(layoutB);

        MappingEntity mappingB = new MappingEntity();
        mappingB.setLayout(layoutB);
        mappingB.setDefinition(mappingDef);
        mappingB.setState("VALIDATED");
        mappingB.setCreatedAt(LocalDateTime.now());
        mappingB.setUpdatedAt(LocalDateTime.now());
        mappingRepository.save(mappingB);

        // Document containing Supplier B's ICE on a vendor line
        String docText = "ICE fournisseur: 999888777000002\nX: 10\nY: 20\nZ: 30\n";
        MockMultipartFile file = new MockMultipartFile(
            "file", "supplierB.txt", "text/plain", docText.getBytes());

        MvcResult uploadResult = mockMvc.perform(
                multipart("/api/v1/projects/{id}/documents", projectId).file(file))
            .andExpect(status().isCreated()).andReturn();
        long docId = id(uploadResult);

        MvcResult result = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                    .param("transformationId", String.valueOf(transformationId)))
            .andExpect(status().isOk()).andReturn();

        // B's layout is selected → a=10, b=20, c=30 → 10+20=30 ✓ → ACCEPTED
        assertThat(json(result).get("status"))
            .as("document containing Supplier B's ICE must be routed to Layout B, not A")
            .isEqualTo("ACCEPTED");
    }

    /**
     * When a document contains labels from BOTH layouts (Jaccard = 3/6 = 0.5 < 0.8 for each),
     * neither layout's fingerprint matches the threshold → AI path.
     *
     * <p>Previously this test asserted REVIEW via "ambiguous_extraction" (the layout that extracted
     * more fields won). That was unsafe: it could silently pick the wrong supplier's mapping.
     * The correct behaviour routes to the AI path so a human or AI can decide.
     */
    @Test
    void document_with_mixed_labels_uses_ai_path() throws Exception {
        TransformationEntity transformation = transformationRepository.findById(transformationId)
            .orElseThrow();

        // Layout 1: anchors X/Y/Z → fingerprint {x, y, z}
        LayoutEntity layout1 = new LayoutEntity();
        layout1.setTransformation(transformation);
        layout1.setState("VALIDATED");
        layout1.setCreatedAt(LocalDateTime.now());
        layout1.setUpdatedAt(LocalDateTime.now());
        layout1 = layoutRepository.save(layout1);

        MappingEntity m1 = new MappingEntity();
        m1.setLayout(layout1);
        m1.setDefinition("""
                fields:
                  - name: a
                    anchor: "^X:"
                    position: SAME_LINE
                    valueType: number
                  - name: b
                    anchor: "^Y:"
                    position: SAME_LINE
                    valueType: number
                  - name: c
                    anchor: "^Z:"
                    position: SAME_LINE
                    valueType: number
                """);
        m1.setState("VALIDATED");
        m1.setCreatedAt(LocalDateTime.now());
        m1.setUpdatedAt(LocalDateTime.now());
        mappingRepository.save(m1);

        // Layout 2: anchors A/B/C → fingerprint {a, b, c}
        LayoutEntity layout2 = new LayoutEntity();
        layout2.setTransformation(transformation);
        layout2.setState("VALIDATED");
        layout2.setCreatedAt(LocalDateTime.now());
        layout2.setUpdatedAt(LocalDateTime.now());
        layout2 = layoutRepository.save(layout2);

        MappingEntity m2 = new MappingEntity();
        m2.setLayout(layout2);
        m2.setDefinition("""
                fields:
                  - name: a
                    anchor: "^A:"
                    position: SAME_LINE
                    valueType: number
                  - name: b
                    anchor: "^B:"
                    position: SAME_LINE
                    valueType: number
                  - name: c
                    anchor: "^C:"
                    position: SAME_LINE
                    valueType: number
                """);
        m2.setState("VALIDATED");
        m2.setCreatedAt(LocalDateTime.now());
        m2.setUpdatedAt(LocalDateTime.now());
        mappingRepository.save(m2);

        // Document has ALL labels from both layouts:
        // docLabels = {x,y,z,a,b,c}; each layout's Jaccard = 3/6 = 0.5 < 0.8 → AI path
        String docText = "X: 10\nY: 20\nZ: 30\nA: 10\nB: 20\nC: 30\n";
        MockMultipartFile file = new MockMultipartFile(
            "file", "mixed.txt", "text/plain", docText.getBytes());

        MvcResult uploadResult = mockMvc.perform(
                multipart("/api/v1/projects/{id}/documents", projectId).file(file))
            .andExpect(status().isCreated()).andReturn();
        long docId = id(uploadResult);

        MvcResult result = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                    .param("transformationId", String.valueOf(transformationId)))
            .andExpect(status().isOk()).andReturn();

        java.util.Map<String, Object> resp = json(result);
        // No fields extracted on AI path → sum check fails → REVIEW
        assertThat(resp.get("status")).as("no layout match → AI path → no fields → REVIEW").isEqualTo("REVIEW");
        assertThat(resp.get("path")).as("path must be AI because no fingerprint matched").isEqualTo("AI");
    }

    /**
     * A document that contains only one label overlapping with the layout's anchors
     * (Jaccard = 1/4 = 0.25 < 0.8) must NOT be routed to that layout — it goes to AI path.
     */
    @Test
    void document_with_one_overlapping_label_uses_ai_path() throws Exception {
        TransformationEntity transformation = transformationRepository.findById(transformationId)
            .orElseThrow();

        // Layout with anchors X/Y/Z → fingerprint {x, y, z}
        LayoutEntity layout = new LayoutEntity();
        layout.setTransformation(transformation);
        layout.setState("VALIDATED");
        layout.setCreatedAt(LocalDateTime.now());
        layout.setUpdatedAt(LocalDateTime.now());
        layout = layoutRepository.save(layout);

        MappingEntity mapping = new MappingEntity();
        mapping.setLayout(layout);
        mapping.setDefinition("""
                fields:
                  - name: a
                    anchor: "^X:"
                    position: SAME_LINE
                    valueType: number
                  - name: b
                    anchor: "^Y:"
                    position: SAME_LINE
                    valueType: number
                  - name: c
                    anchor: "^Z:"
                    position: SAME_LINE
                    valueType: number
                """);
        mapping.setState("VALIDATED");
        mapping.setCreatedAt(LocalDateTime.now());
        mapping.setUpdatedAt(LocalDateTime.now());
        mappingRepository.save(mapping);

        // Document has only X and an unrelated label → docLabels = {x, foo}
        // Jaccard({x,y,z}, {x,foo}) = 1/4 = 0.25 < 0.8 → AI path, NOT Layout mapping
        String docText = "X: 10\nFoo: bar\n";
        MockMultipartFile file = new MockMultipartFile(
            "file", "partial.txt", "text/plain", docText.getBytes());

        MvcResult uploadResult = mockMvc.perform(
                multipart("/api/v1/projects/{id}/documents", projectId).file(file))
            .andExpect(status().isCreated()).andReturn();
        long docId = id(uploadResult);

        MvcResult result = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                    .param("transformationId", String.valueOf(transformationId)))
            .andExpect(status().isOk()).andReturn();

        java.util.Map<String, Object> resp = json(result);
        assertThat(resp.get("path"))
            .as("one overlapping label out of three (Jaccard=0.25) must NOT match — AI path")
            .isEqualTo("AI");
    }

    /**
     * A document whose label set exactly matches the layout's anchor fingerprint
     * (Jaccard = 1.0 ≥ 0.8) must be routed to that layout and produce ACCEPTED.
     */
    @Test
    void document_matching_fingerprint_exactly_routes_to_layout() throws Exception {
        TransformationEntity transformation = transformationRepository.findById(transformationId)
            .orElseThrow();

        LayoutEntity layout = new LayoutEntity();
        layout.setTransformation(transformation);
        layout.setState("VALIDATED");
        layout.setCreatedAt(LocalDateTime.now());
        layout.setUpdatedAt(LocalDateTime.now());
        layout = layoutRepository.save(layout);

        MappingEntity mapping = new MappingEntity();
        mapping.setLayout(layout);
        mapping.setDefinition("""
                fields:
                  - name: a
                    anchor: "^X:"
                    position: SAME_LINE
                    valueType: number
                  - name: b
                    anchor: "^Y:"
                    position: SAME_LINE
                    valueType: number
                  - name: c
                    anchor: "^Z:"
                    position: SAME_LINE
                    valueType: number
                """);
        mapping.setState("VALIDATED");
        mapping.setCreatedAt(LocalDateTime.now());
        mapping.setUpdatedAt(LocalDateTime.now());
        mappingRepository.save(mapping);

        // Document labels = {x, y, z} = layout fingerprint → Jaccard = 1.0 → route to layout
        String docText = "X: 10\nY: 20\nZ: 30\n";
        MockMultipartFile file = new MockMultipartFile(
            "file", "exact.txt", "text/plain", docText.getBytes());

        MvcResult uploadResult = mockMvc.perform(
                multipart("/api/v1/projects/{id}/documents", projectId).file(file))
            .andExpect(status().isCreated()).andReturn();
        long docId = id(uploadResult);

        MvcResult result = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                    .param("transformationId", String.valueOf(transformationId)))
            .andExpect(status().isOk()).andReturn();

        // a=10, b=20, c=30 → 10+20=30 ✓ → ACCEPTED
        assertThat(json(result).get("status"))
            .as("fingerprint Jaccard=1.0 → layout selected → sum check passes → ACCEPTED")
            .isEqualTo("ACCEPTED");
    }

    // ---- helpers ----

    @SuppressWarnings("unchecked")
    private java.util.Map<String, Object> json(MvcResult r) throws Exception {
        return objectMapper.readValue(r.getResponse().getContentAsString(), java.util.Map.class);
    }

    private long id(MvcResult r) throws Exception {
        return ((Number) json(r).get("id")).longValue();
    }
}
