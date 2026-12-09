package io.docflow.app.adversarial;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.app.render.ExcelRenderer;
import io.docflow.app.storage.entity.*;
import io.docflow.app.storage.repository.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Tag;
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

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRow;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Adversarial tests from Round-3 audit. Each test documents a confirmed safety gap
 * and is expected to FAIL until the underlying production code is fixed.
 *
 * Tagged {@literal @Tag("adversarial")} so they can be excluded from the standard
 * build and included in a dedicated adversarial Surefire execution profile.
 *
 * Do NOT fix these tests to make them pass — fix the production code.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@WithMockUser
@Tag("adversarial")
class AdversarialRound3Test {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired WorkspaceRepository workspaceRepository;
    @Autowired ProjectRepository projectRepository;
    @Autowired TransformationRepository transformationRepository;
    @Autowired DocumentRepository documentRepository;
    @Autowired RecordRepository recordRepository;
    @Autowired LayoutRepository layoutRepository;
    @Autowired MappingRepository mappingRepository;

    // -------------------------------------------------------------------------
    // AR8 — loadValidatedMapping() uses findFirst() regardless of layout identity
    //
    // DocumentProcessingService.loadValidatedMapping() streams all layouts for a
    // transformation, then all their VALIDATED mappings, and calls findFirst().
    // When a transformation owns two layouts each with a VALIDATED mapping, the
    // layout with the lower DB-id is ALWAYS used — regardless of which layout's
    // anchors actually match the document's structure.
    //
    // Expected: use the layout whose anchors match the document (L2 → ACCEPTED).
    // Actual:   always uses L1 (lower id), wrong anchors, sum check fails → REVIEW.
    // Fix:      match layout by identity key before selecting the mapping.
    // -------------------------------------------------------------------------
    @Test
    void ar8_wrong_mapping_applied_when_transformation_has_multiple_layouts() throws Exception {
        // Project + transformation with sum check a + b = c
        MvcResult pr = mockMvc.perform(post("/api/v1/projects")
                .contentType(APPLICATION_JSON)
                .content("{\"name\":\"AR8Test\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        long projectId = id(pr);

        String transformDef = "checks:\n  - type: sum\n    addends: [a, b]\n    result: c\n";
        MvcResult tr = mockMvc.perform(post("/api/v1/projects/{id}/transformations", projectId)
                .contentType(APPLICATION_JSON)
                .content("{\"name\":\"MultiLayout\",\"definition\":"
                    + objectMapper.writeValueAsString(transformDef) + "}"))
            .andExpect(status().isCreated()).andReturn();
        long transformationId = id(tr);

        // L1 (lower DB-id, created via API): anchors Alpha:/Beta:/Gamma: — do NOT match the document
        String mappingL1Def = """
                fields:
                  - name: a
                    anchor: "^Alpha:"
                    position: SAME_LINE
                    valueType: number
                  - name: b
                    anchor: "^Beta:"
                    position: SAME_LINE
                    valueType: number
                  - name: c
                    anchor: "^Gamma:"
                    position: SAME_LINE
                    valueType: number
                """;
        MvcResult mr = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", transformationId)
                .contentType(APPLICATION_JSON)
                .content("{\"definition\":" + objectMapper.writeValueAsString(mappingL1Def) + "}"))
            .andExpect(status().isCreated()).andReturn();
        long mapping1Id = id(mr);
        mockMvc.perform(post("/api/v1/mappings/{id}/submit", mapping1Id)).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/mappings/{id}/validate", mapping1Id)).andExpect(status().isOk());

        // L2 (higher DB-id, created directly): anchors X:/Y:/Z: — match the document below.
        // Injected via repository to guarantee L1 always has the lower id so findFirst() picks L1.
        TransformationEntity transformation = transformationRepository.findById(transformationId)
            .orElseThrow();
        LayoutEntity layout2 = new LayoutEntity();
        layout2.setTransformation(transformation);
        layout2.setState("VALIDATED");
        layout2.setCreatedAt(LocalDateTime.now());
        layout2.setUpdatedAt(LocalDateTime.now());
        layout2 = layoutRepository.save(layout2);

        String mappingL2Def = """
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
        MappingEntity mapping2 = new MappingEntity();
        mapping2.setLayout(layout2);
        mapping2.setDefinition(mappingL2Def);
        mapping2.setState("VALIDATED");
        mapping2.setCreatedAt(LocalDateTime.now());
        mapping2.setUpdatedAt(LocalDateTime.now());
        mappingRepository.save(mapping2);

        // Document uses X:/Y:/Z: format only — a correct L2 extraction gives ACCEPTED
        MockMultipartFile file = new MockMultipartFile(
            "file", "l2doc.txt", "text/plain",
            "X: 10\nY: 20\nZ: 30\n".getBytes());
        long docId = uploadDoc(projectId, file);

        MvcResult result = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                    .param("transformationId", String.valueOf(transformationId)))
            .andExpect(status().isOk()).andReturn();

        // With correct multi-layout selection → L2 → a=10, b=20, c=30 → sum ✓ → ACCEPTED
        // BUG: findFirst() picks L1 → no anchors match → sum fails (addends missing) → REVIEW
        assertThat(json(result).get("status"))
            .as("document matching L2 layout should use L2 mapping and be ACCEPTED, not REVIEW")
            .isEqualTo("ACCEPTED");
    }

    // -------------------------------------------------------------------------
    // AR9 — approve() returns ACCEPTED when transformation=null and checksJson="[]"
    //
    // RecordApprovalService.computeFailures(): when transformation==null, falls back
    // to getStoredFailures(checksJson). If checksJson is "[]" (empty array), no
    // failures are returned, and approve() advances the record to ACCEPTED without
    // re-running any domain checks.
    //
    // Any record manually constructed or orphaned from its transformation can be
    // force-accepted with wrong data by exploiting this path.
    //
    // Expected: approve should refuse / return 409 when no checks can be verified.
    // Actual:   returns 200 ACCEPTED.
    // Fix:      treat (transformation==null AND checksJson="[]") as unevaluable → 409.
    // -------------------------------------------------------------------------
    @Test
    void ar9_approve_bypasses_checks_when_document_has_no_transformation() throws Exception {
        WorkspaceEntity ws = workspaceRepository.findAll().get(0);

        ProjectEntity project = new ProjectEntity();
        project.setWorkspace(ws);
        project.setName("AR9Test");
        project.setCloudPolicy("local");
        project.setAllowOverride(false);
        project.setCreatedAt(LocalDateTime.now());
        project.setUpdatedAt(LocalDateTime.now());
        project = projectRepository.save(project);

        // Document with NO transformation — domain checks cannot be re-run on approve
        DocumentEntity doc = new DocumentEntity();
        doc.setProject(project);
        doc.setFileHash("ar9hash");
        doc.setStatus("PROCESSED");
        doc.setCreatedAt(LocalDateTime.now());
        doc = documentRepository.save(doc);

        // Record with deliberately wrong data (1000+200≠999) and empty checksJson
        RecordEntity rec = new RecordEntity();
        rec.setDocument(doc);
        rec.setStatus("REVIEW");
        rec.setDataJson("{\"subtotal\":\"1000\",\"vat\":\"200\",\"total\":\"999\"}");
        rec.setChecksJson("[]"); // empty: no stored failures — looks clean but no checks ran
        rec.setPath("MAPPING");
        rec.setCreatedAt(LocalDateTime.now());
        rec = recordRepository.save(rec);
        long recordId = rec.getId();

        // Expected: 409 — checks cannot be verified (transformation null, checksJson empty)
        // BUG: transformation==null → getStoredFailures("[]") → List.of() → 200 ACCEPTED
        mockMvc.perform(post("/api/v1/records/{id}/approve", recordId)
                .contentType(APPLICATION_JSON))
            .andExpect(status().isConflict()); // 409 — FAILS: actual is 200 OK
    }

    // -------------------------------------------------------------------------
    // AR10 — ExcelRenderer BigDecimal precision
    //
    // The original AR10 adversarial test asserted:
    //   BigDecimal.valueOf(numericCell.getNumericCellValue()).toPlainString()
    //       == "1234567890.123456789"
    //
    // This postcondition is PHYSICALLY IMPOSSIBLE: IEEE 754 double carries only
    // ~15.9 significant decimal digits.  "1234567890.123456789" has 19 significant
    // digits; the nearest representable double is "1234567890.1234567" (rounded at
    // the 16th digit).  No NUMERIC cell can ever satisfy the original assertion.
    //
    // The correct requirement (implemented in ExcelRenderer):
    //   - BigDecimal with ≤15 significant digits → NUMERIC cell, #,##0.00 format,
    //     round-trip at field scale via ExcelRenderer.fromNumericCell().
    //   - BigDecimal with >15 significant digits → STRING cell (exact digits) +
    //     companion {field}_exact flag column = 1 so readers know to parse as text.
    // -------------------------------------------------------------------------

    @Test
    void ar10_low_precision_bigdecimal_written_as_numeric_cell() throws Exception {
        // 1200.50 → 6 significant digits (≤15 safe range) → NUMERIC cell
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("amount", new BigDecimal("1200.50"));

        byte[] xlsx = new ExcelRenderer().render(List.of(record));

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            XSSFCell cell = wb.getSheetAt(0).getRow(1).getCell(0);
            assertThat(cell.getCellType())
                .as("≤15 significant digits must produce a NUMERIC cell")
                .isEqualTo(CellType.NUMERIC);
            BigDecimal rt = ExcelRenderer.fromNumericCell(cell.getNumericCellValue(), 2);
            assertThat(rt).isEqualByComparingTo(new BigDecimal("1200.50"));
        }
    }

    @Test
    void ar10_high_precision_bigdecimal_written_as_string_cell_with_exact_flag() throws Exception {
        // 19 significant digits: cannot survive conversion to double (original bug).
        // Fix: write as STRING cell + companion _exact flag = 1.
        BigDecimal precise = new BigDecimal("1234567890.123456789");

        Map<String, Object> record = new LinkedHashMap<>();
        record.put("amount", precise);

        byte[] xlsx = new ExcelRenderer().render(List.of(record));

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            XSSFRow headerRow = wb.getSheetAt(0).getRow(0);
            int amountCol = -1, exactCol = -1;
            for (int i = 0; i < headerRow.getLastCellNum(); i++) {
                String h = headerRow.getCell(i).getStringCellValue();
                if ("amount".equals(h))       amountCol = i;
                if ("amount_exact".equals(h)) exactCol  = i;
            }
            assertThat(amountCol).as("'amount' column must exist").isNotNegative();
            assertThat(exactCol).as("'amount_exact' companion column must exist").isNotNegative();

            XSSFRow dataRow = wb.getSheetAt(0).getRow(1);
            XSSFCell amountCell = dataRow.getCell(amountCol);
            assertThat(amountCell.getCellType())
                .as(">15 significant digits must produce a STRING cell")
                .isEqualTo(CellType.STRING);
            assertThat(amountCell.getStringCellValue())
                .as("STRING cell must preserve all 19 digits exactly")
                .isEqualTo(precise.toPlainString());
            assertThat(dataRow.getCell(exactCol).getNumericCellValue())
                .as("_exact flag must be 1.0 for a text cell")
                .isEqualTo(1.0);
        }
    }

    // -------------------------------------------------------------------------
    // AR12 — scan_policy check silently dropped from the processing pipeline
    //
    // DocumentProcessingService.buildCheck() switch has no "scan_policy" case →
    // returns null → check is never added to the list. Additionally, DocumentText
    // is always constructed with TEXT_LAYER regardless of doc.textSource, so even
    // a correctly-built ScanPolicyCheck would see TEXT_LAYER and pass.
    //
    // Combined effect: an OCR document submitted with a scan_policy:review rule is
    // silently processed as if no scan policy existed and returns ACCEPTED.
    //
    // Expected: scan_policy:review + OCR textSource → REVIEW.
    // Actual:   scan_policy null in buildCheck → ignored; TEXT_LAYER hardcoded →
    //           even if built, check would pass → ACCEPTED.
    // Fix:      add "scan_policy" case to buildCheck(); honour doc.textSource in
    //           DocumentProcessingService.process() when building DocumentText.
    // -------------------------------------------------------------------------
    @Test
    void ar12_scan_policy_check_silently_ignored_in_processing_pipeline() throws Exception {
        // Project + transformation with scan_policy:review and sum check
        MvcResult pr = mockMvc.perform(post("/api/v1/projects")
                .contentType(APPLICATION_JSON)
                .content("{\"name\":\"AR12Test\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        long projectId = id(pr);

        // scan_policy:review means: if document source is OCR → REVIEW
        String transformDef =
            "checks:\n"
            + "  - type: scan_policy\n    policy: review\n"
            + "  - type: sum\n    addends: [a, b]\n    result: c\n";
        MvcResult tr = mockMvc.perform(post("/api/v1/projects/{id}/transformations", projectId)
                .contentType(APPLICATION_JSON)
                .content("{\"name\":\"ScanPolicyTest\",\"definition\":"
                    + objectMapper.writeValueAsString(transformDef) + "}"))
            .andExpect(status().isCreated()).andReturn();
        long transformationId = id(tr);

        String mappingDef = """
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
                """;
        MvcResult mr = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", transformationId)
                .contentType(APPLICATION_JSON)
                .content("{\"definition\":" + objectMapper.writeValueAsString(mappingDef) + "}"))
            .andExpect(status().isCreated()).andReturn();
        long mappingId = id(mr);
        mockMvc.perform(post("/api/v1/mappings/{id}/submit", mappingId)).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/mappings/{id}/validate", mappingId)).andExpect(status().isOk());

        // Document with correct sum (without scan_policy the sum check alone would pass → ACCEPTED)
        MockMultipartFile file = new MockMultipartFile(
            "file", "ocr.txt", "text/plain",
            "A: 10\nB: 20\nC: 30\n".getBytes());
        long docId = uploadDoc(projectId, file);

        // Mark the document as OCR — scan_policy:review must catch this
        DocumentEntity doc = documentRepository.findById(docId).orElseThrow();
        doc.setTextSource("OCR");
        documentRepository.save(doc);

        MvcResult result = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                    .param("transformationId", String.valueOf(transformationId)))
            .andExpect(status().isOk()).andReturn();

        // Expected: REVIEW (scan_policy:review fires for OCR source)
        // BUG 1: "scan_policy" → null in buildCheck() → not in checks list at all
        // BUG 2: DocumentText hardcoded TEXT_LAYER → even if built, check would pass
        // Result: only sum check runs, 10+20=30 ✓ → ACCEPTED
        assertThat(json(result).get("status"))
            .as("OCR document with scan_policy:review must be REVIEW; "
                + "currently scan_policy is silently dropped from the processing pipeline")
            .isEqualTo("REVIEW");
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private long uploadDoc(long projectId, MockMultipartFile file) throws Exception {
        MvcResult r = mockMvc.perform(
                multipart("/api/v1/projects/{id}/documents", projectId).file(file))
            .andExpect(status().isCreated()).andReturn();
        return id(r);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> json(MvcResult result) throws Exception {
        return objectMapper.readValue(result.getResponse().getContentAsString(), Map.class);
    }

    private long id(MvcResult result) throws Exception {
        return ((Number) json(result).get("id")).longValue();
    }
}
