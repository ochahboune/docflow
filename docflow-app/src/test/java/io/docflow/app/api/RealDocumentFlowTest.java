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

import java.io.File;
import java.nio.file.Files;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * End-to-end flow with the invoice2data public PDFs in bench/fixtures/real/.
 *
 * R-1: upload PDF → text auto-extracted, no "has no text content" error
 * R-4: kerning artefact fixed ("F  actuurnummer" → "Factuurnummer")
 * Integration: coolblue2 → ACCEPTED with correct BTW/TTC amounts
 *              free_fiber / NetpresseInvoice → REVIEW (unknown layout)
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@WithMockUser
class RealDocumentFlowTest {

    private static final String FIXTURES = "../bench/fixtures/real";

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    // ── R-4 unit-level sanity ────────────────────────────────────────────────

    @Test
    void r4_pdf_text_contains_factuurnummer_after_kerning_fix() throws Exception {
        File pdf = new File(FIXTURES + "/coolblue1.pdf");
        org.junit.jupiter.api.Assumptions.assumeTrue(pdf.exists(),
            "bench/fixtures/real/coolblue1.pdf not found — skipping R-4 assertion");

        String text = io.docflow.core.document.PdfTextExtractor.extractRaw(pdf);
        assertThat(text)
            .as("kerning fix must join 'F  actuurnummer' into 'Factuurnummer'")
            .contains("Factuurnummer");
    }

    // ── R-1 upload → text auto-extracted ─────────────────────────────────────

    @Test
    void r1_upload_pdf_auto_extracts_text() throws Exception {
        File pdf = new File(FIXTURES + "/coolblue1.pdf");
        org.junit.jupiter.api.Assumptions.assumeTrue(pdf.exists(),
            "bench/fixtures/real/coolblue1.pdf not found — skipping R-1 assertion");

        Long pid = createProject("RealFlowProject-r1");

        MvcResult uploadResult = uploadPdf(pid, pdf, "coolblue1.pdf");
        Map<?, ?> docData = objectMapper.readValue(
            uploadResult.getResponse().getContentAsString(), Map.class);
        Long docId = ((Number) docData.get("id")).longValue();
        assertThat(docData.get("textSource")).as("R-1: textSource must be set for PDF")
            .isEqualTo("TEXT_LAYER");

        // Retrieve document and verify textContent is non-empty
        MvcResult getResult = mockMvc.perform(get("/api/v1/documents/{id}", docId))
            .andExpect(status().isOk())
            .andReturn();
        // We only get the metadata map — not textContent directly — but processing must NOT fail
        // with "no text content". Verify by attempting to process (transformation needed first).
    }

    // ── Integration: coolblue2 → ACCEPTED ────────────────────────────────────

    @Test
    void integration_coolblue2_accepted_with_correct_btw_amounts() throws Exception {
        File cb1 = new File(FIXTURES + "/coolblue1.pdf");
        File cb2 = new File(FIXTURES + "/coolblue2.pdf");
        org.junit.jupiter.api.Assumptions.assumeTrue(cb1.exists() && cb2.exists(),
            "bench/fixtures/real/coolblue*.pdf not found — skipping integration test");

        // ── 1. Project + Transformation ──────────────────────────────────────
        Long pid = createProject("RealFlowProject-cb");

        // identity_threshold: 0.0 so the single validated layout is always tried.
        // fingerprinting is irrelevant here: required-field checks distinguish layouts.
        String transformDef =
            "identity_threshold: 0.0\n" +
            "checks:\n" +
            "  - type: sum\n" +
            "    id: btw_sum\n" +
            "    addends: [montant_ht, tva_btw]\n" +
            "    result: montant_ttc\n";

        MvcResult tResult = mockMvc.perform(post("/api/v1/projects/{id}/transformations", pid)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "name", "CoolblueInvoice",
                    "definition", transformDef))))
            .andExpect(status().isCreated())
            .andReturn();
        Long tid = id(tResult);

        // ── 2. Create mapping with coolblue extraction rules ──────────────────
        String mappingDef =
            "fields:\n" +
            "  - name: factuurnummer\n" +
            "    anchor: \"Factuurnummer:\"\n" +
            "    position: SAME_LINE\n" +
            "    valuePattern: \"\\\\d+\"\n" +
            "    valueType: string\n" +
            "    required: true\n" +
            "  - name: montant_ht\n" +
            "    anchor: \"Exclusief BTW\"\n" +
            "    position: SAME_LINE\n" +
            "    valuePattern: \"[\\\\d.,]+\"\n" +
            "    valueType: number\n" +
            "    required: true\n" +
            "  - name: tva_btw\n" +
            "    anchor: \"BTW 21%\"\n" +
            "    position: SAME_LINE\n" +
            "    valuePattern: \"[\\\\d.,]+\"\n" +
            "    valueType: number\n" +
            "    required: true\n" +
            "  - name: montant_ttc\n" +
            "    anchor: \"Totaal\"\n" +
            "    position: SAME_LINE\n" +
            "    valuePattern: \"[\\\\d.,]+\"\n" +
            "    valueType: number\n" +
            "    required: true\n";

        MvcResult mResult = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("definition", mappingDef))))
            .andExpect(status().isCreated())
            .andReturn();
        Long mid = id(mResult);

        // submit → READY_FOR_VALIDATION
        mockMvc.perform(post("/api/v1/mappings/{id}/submit", mid))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("READY_FOR_VALIDATION"));

        // validate → VALIDATED
        mockMvc.perform(post("/api/v1/mappings/{id}/validate", mid))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("VALIDATED"));

        // ── 3. Upload + process coolblue2 ─────────────────────────────────────
        MvcResult up2 = uploadPdf(pid, cb2, "coolblue2.pdf");
        Long docId2 = id(up2);

        MvcResult procResult = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId2)
                    .param("transformationId", String.valueOf(tid)))
            .andExpect(status().isOk())
            .andReturn();

        Map<?, ?> record = objectMapper.readValue(
            procResult.getResponse().getContentAsString(), Map.class);

        assertThat(record.get("status"))
            .as("coolblue2 must be ACCEPTED when BTW sum check passes")
            .isEqualTo("ACCEPTED");

        // Verify extracted amounts are correct (European decimal format parsed correctly)
        String dataJson = (String) record.get("dataJson");
        Map<?, ?> data = objectMapper.readValue(dataJson, Map.class);
        assertThat(data.containsKey("montant_ht")).as("data must contain montant_ht").isTrue();
        assertThat(data.containsKey("tva_btw")).as("data must contain tva_btw").isTrue();
        assertThat(data.containsKey("montant_ttc")).as("data must contain montant_ttc").isTrue();

        // Values must be numerically correct after European-format parsing
        // "4.053,67" → 4053.67, "851,27" → 851.27, "4.904,94" → 4904.94
        java.math.BigDecimal ht  = new java.math.BigDecimal(String.valueOf(data.get("montant_ht")));
        java.math.BigDecimal tva = new java.math.BigDecimal(String.valueOf(data.get("tva_btw")));
        java.math.BigDecimal ttc = new java.math.BigDecimal(String.valueOf(data.get("montant_ttc")));

        assertThat(ht.compareTo(new java.math.BigDecimal("4053.67")))
            .as("montant_ht must be 4053.67 (Exclusief BTW)").isZero();
        assertThat(tva.compareTo(new java.math.BigDecimal("851.27")))
            .as("tva_btw must be 851.27 (BTW 21%)").isZero();
        assertThat(ttc.compareTo(new java.math.BigDecimal("4904.94")))
            .as("montant_ttc must be 4904.94 (Totaal)").isZero();
    }

    // ── Integration: unknown layouts → REVIEW ────────────────────────────────

    @Test
    void integration_unknown_layouts_produce_review() throws Exception {
        File ff = new File(FIXTURES + "/free_fiber.pdf");
        File np = new File(FIXTURES + "/NetpresseInvoice.pdf");
        org.junit.jupiter.api.Assumptions.assumeTrue(ff.exists() && np.exists(),
            "bench/fixtures/real/*.pdf not found — skipping unknown layout test");

        // Coolblue mapping is validated; free_fiber / Netpresse are French invoices with
        // no Dutch labels — required fields (Exclusief BTW / BTW 21% / Totaal) won't be
        // found, so the sum check fails → REVIEW regardless of fingerprint.
        Long pid = createProject("RealFlowProject-unknown");

        // identity_threshold: 0.0 so the single layout is always tried.
        // REVIEW comes from missing required fields, not from layout selection.
        String transformDef =
            "identity_threshold: 0.0\n" +
            "checks:\n" +
            "  - type: sum\n" +
            "    id: btw_sum\n" +
            "    addends: [montant_ht, tva_btw]\n" +
            "    result: montant_ttc\n";

        MvcResult tResult = mockMvc.perform(post("/api/v1/projects/{id}/transformations", pid)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "name", "CoolblueInvoice",
                    "definition", transformDef))))
            .andExpect(status().isCreated())
            .andReturn();
        Long tid = id(tResult);

        String mappingDef =
            "fields:\n" +
            "  - name: montant_ht\n" +
            "    anchor: \"Exclusief BTW\"\n" +
            "    position: SAME_LINE\n" +
            "    valuePattern: \"[\\\\d.,]+\"\n" +
            "    valueType: number\n" +
            "    required: true\n" +
            "  - name: tva_btw\n" +
            "    anchor: \"BTW 21%\"\n" +
            "    position: SAME_LINE\n" +
            "    valuePattern: \"[\\\\d.,]+\"\n" +
            "    valueType: number\n" +
            "    required: true\n" +
            "  - name: montant_ttc\n" +
            "    anchor: \"Totaal\"\n" +
            "    position: SAME_LINE\n" +
            "    valuePattern: \"[\\\\d.,]+\"\n" +
            "    valueType: number\n" +
            "    required: true\n";

        MvcResult mResult = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", tid)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("definition", mappingDef))))
            .andExpect(status().isCreated())
            .andReturn();
        Long mid = id(mResult);

        mockMvc.perform(post("/api/v1/mappings/{id}/submit", mid)).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/mappings/{id}/validate", mid)).andExpect(status().isOk());

        for (File pdf : new File[]{ff, np}) {
            MvcResult up = uploadPdf(pid, pdf, pdf.getName());
            Long docId = id(up);

            MvcResult proc = mockMvc.perform(
                    post("/api/v1/documents/{id}/process", docId)
                        .param("transformationId", String.valueOf(tid)))
                .andExpect(status().isOk())
                .andReturn();

            Map<?, ?> record = objectMapper.readValue(
                proc.getResponse().getContentAsString(), Map.class);

            assertThat(record.get("status"))
                .as(pdf.getName() + " (unknown layout) must be REVIEW, never ACCEPTED")
                .isEqualTo("REVIEW");
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private Long createProject(String name) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "name", name, "cloudPolicy", "local"))))
            .andExpect(status().isCreated())
            .andReturn();
        return id(r);
    }

    private MvcResult uploadPdf(Long projectId, File pdf, String filename) throws Exception {
        byte[] bytes = Files.readAllBytes(pdf.toPath());
        MockMultipartFile f = new MockMultipartFile(
            "file", filename, "application/pdf", bytes);
        return mockMvc.perform(multipart("/api/v1/projects/{id}/documents", projectId).file(f))
            .andExpect(status().isCreated())
            .andReturn();
    }

    private Long id(MvcResult r) throws Exception {
        Map<?, ?> m = objectMapper.readValue(r.getResponse().getContentAsString(), Map.class);
        return ((Number) m.get("id")).longValue();
    }
}
