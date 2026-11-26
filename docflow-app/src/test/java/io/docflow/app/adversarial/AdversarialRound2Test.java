package io.docflow.app.adversarial;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.app.storage.entity.*;
import io.docflow.app.storage.repository.*;
import io.docflow.core.ai.OllamaExtractor;
import io.docflow.core.check.EvidenceCheck;
import io.docflow.core.document.DocumentText;
import io.docflow.core.model.*;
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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Adversarial tests from Round-2 audit. Each test documents a confirmed safety gap
 * and is expected to FAIL until the underlying production code is fixed.
 *
 * Tagged @Tag("adversarial") so they are excluded from the standard build but
 * included in the dedicated adversarial Surefire execution profile.
 *
 * Do NOT fix these tests to make them pass — fix the production code.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@WithMockUser
class AdversarialRound2Test {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    @Autowired WorkspaceRepository workspaceRepository;
    @Autowired ProjectRepository projectRepository;
    @Autowired DocumentRepository documentRepository;
    @Autowired RecordRepository recordRepository;

    // -------------------------------------------------------------------------
    // AR1 — OllamaExtractor sends real values to AI without a leak check
    //
    // ClaudeExtractor calls Anonymiser.hasLeak() and throws SecurityException
    // before any HTTP call. OllamaExtractor has no such guard: it immediately
    // builds a prompt and calls the HTTP endpoint. A document with a real ICE
    // number, IBAN, or amount must NEVER be forwarded to any external model
    // without anonymisation (CLAUDE.md rule 7).
    //
    // Expected: SecurityException thrown before the HTTP call.
    // Actual:   No exception thrown; the ICE is silently included in the prompt.
    // Fix:      Add `if (Anonymiser.hasLeak(text, Set.of())) throw new SecurityException(...)`
    //           at the top of OllamaExtractor.extract(), mirroring ClaudeExtractor.
    // -------------------------------------------------------------------------
    @Test
    void ar1_ollama_extractor_no_leak_check_before_api_call() {
        // Port 19997 is not in use; connection is refused immediately.
        // The test must fail *before* any network attempt — with SecurityException.
        OllamaExtractor extractor = new OllamaExtractor(
                "http://localhost:19997", "test-model", null);

        TransformationDefinition def = new TransformationDefinition();
        def.setSchema(Map.of("properties", Map.of("ice", Map.of("type", "string"))));
        def.setFieldDescriptions(Map.of("ice", "ICE vendor"));

        // A real 15-digit Moroccan ICE number must trigger the leak check.
        String textWithRealIce = "Fournisseur ICE: 123456789000001\nTotal: 1 200,00";

        // Expect SecurityException (same contract as ClaudeExtractor).
        // FAILS: OllamaExtractor throws no SecurityException — the ICE
        // reaches the prompt builder and would be sent to the model.
        assertThatThrownBy(() -> extractor.extract(textWithRealIce, def, null))
                .as("OllamaExtractor must throw SecurityException on leaked ICE, same as ClaudeExtractor")
                .isInstanceOf(SecurityException.class);
    }

    // -------------------------------------------------------------------------
    // AR2 — POST /records/{id}/approve promotes REVIEW to ACCEPTED without
    //       re-running any checks
    //
    // Safety rule (CLAUDE.md): ACCEPTED only if every enabled check passes.
    // approveRecord() calls r.setStatus("ACCEPTED") with no check invocation.
    // A human can approve a record whose SumCheck still fails, producing an
    // ACCEPTED record with demonstrably wrong amounts.
    //
    // Expected: approve endpoint re-runs checks; returns REVIEW if any fails.
    //           (Or at minimum: requires the caller to supply corrected data
    //           that actually passes all checks before promoting to ACCEPTED.)
    // Actual:   Any REVIEW record — including one with a wrong total — becomes
    //           ACCEPTED on a single POST call.
    // Fix:      approveRecord() must re-run DocumentProcessingService.process()
    //           or validate that all checks pass on the stored data before
    //           persisting status=ACCEPTED.
    // -------------------------------------------------------------------------
    @Test
    void ar2_approve_bypasses_check_rerun() throws Exception {
        // Build: project → transformation (SumCheck) → validated mapping
        long[] ids = setupSumCheckPipeline();
        long projectId        = ids[0];
        long transformationId = ids[1];

        // Document with wrong total: 1000 + 200 ≠ 999.99 → SumCheck fails → REVIEW
        MockMultipartFile file = new MockMultipartFile(
                "file", "wrong-total.txt", "text/plain",
                ("Invoice 2024-X\nSubtotal: 1000.00\nVAT: 200.00\nTotal: 999.99\n").getBytes());

        MvcResult docResult = mockMvc.perform(
                multipart("/api/v1/projects/{id}/documents", projectId).file(file))
                .andExpect(status().isCreated()).andReturn();
        long docId = id(docResult);

        MvcResult processResult = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                        .param("transformationId", String.valueOf(transformationId)))
                .andExpect(status().isOk()).andReturn();

        Map<String, Object> record = json(processResult);
        // SumCheck: 1000 + 200 = 1200 ≠ 999.99 → must be REVIEW
        assertThat(record.get("status")).as("wrong total must produce REVIEW").isEqualTo("REVIEW");
        long recordId = ((Number) record.get("recordId")).longValue();

        // Approve without correcting the data
        MvcResult approveResult = mockMvc.perform(
                post("/api/v1/records/{id}/approve", recordId))
                .andExpect(status().isOk()).andReturn();

        Map<String, Object> approved = json(approveResult);

        // FAILS: status becomes ACCEPTED even though SumCheck still fails on the stored data.
        // A correct implementation would refuse approval or re-run checks and return REVIEW.
        assertThat(approved.get("status"))
                .as("approve must not set ACCEPTED when SumCheck still fails on stored data")
                .isNotEqualTo("ACCEPTED");
    }

    // -------------------------------------------------------------------------
    // AR3 — PATCH /records/{id} corrections are silently discarded
    //
    // RecordController.patchRecord() calls r.setUpdatedAt(LocalDateTime.now())
    // but updatedAt is @Transient in RecordEntity — it is never stored in the
    // database.  The corrections map from RecordPatchRequest is completely
    // ignored; the corrected values are never written to data_json.
    //
    // Expected: after PATCH {"corrections":{"total":"1200.00"}}, the record's
    //           data_json reflects the correction on subsequent GET.
    // Actual:   data_json is unchanged; the original wrong value persists.
    // Fix:      patchRecord() must write correction entries to data_json (or a
    //           dedicated corrections table) and persist them.
    // -------------------------------------------------------------------------
    @Test
    void ar3_patch_corrections_not_persisted() throws Exception {
        // Insert a record directly with a known wrong value
        WorkspaceEntity ws = workspaceRepository.findAll().get(0);

        ProjectEntity project = new ProjectEntity();
        project.setWorkspace(ws);
        project.setName("AR3 Project");
        project.setCloudPolicy("local");
        project.setCreatedAt(LocalDateTime.now());
        project.setUpdatedAt(LocalDateTime.now());
        project = projectRepository.save(project);

        DocumentEntity doc = new DocumentEntity();
        doc.setProject(project);
        doc.setFileHash("ar3hash");
        doc.setFileName("ar3.txt");
        doc.setStatus("REVIEW");
        doc.setCreatedAt(LocalDateTime.now());
        doc = documentRepository.save(doc);

        RecordEntity rec = new RecordEntity();
        rec.setDocument(doc);
        rec.setStatus("REVIEW");
        rec.setDataJson("{\"total\":\"999.99\"}");
        rec.setChecksJson("[]");
        rec.setPath("MAPPING");
        rec.setCreatedAt(LocalDateTime.now());
        rec = recordRepository.save(rec);
        long recordId = rec.getId();

        // Apply correction via PATCH
        mockMvc.perform(patch("/api/v1/records/{id}", recordId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"corrections\":{\"total\":\"1200.00\"}}"))
                .andExpect(status().isOk());

        // Reload from DB and verify correction was persisted
        RecordEntity reloaded = recordRepository.findById(recordId).orElseThrow();

        // FAILS: dataJson still contains "999.99"; the correction to "1200.00" was lost.
        assertThat(reloaded.getDataJson())
                .as("PATCH correction must update data_json in the database")
                .contains("1200.00")
                .doesNotContain("999.99");
    }

    // -------------------------------------------------------------------------
    // AR4 — Transformation with checks: [] accepts any document vacuously
    //
    // DocumentProcessingService.parseChecks() always appends EvidenceCheck when
    // no other checks are present. When the mapping has no fields (fields: []),
    // MappingExtractor returns an empty ExtractionResult. EvidenceCheck iterates
    // over zero fields and returns PASS. RecordBuilder sees one passing check and
    // returns ACCEPTED — without any domain validation.
    //
    // Expected: REVIEW (no domain checks — transformation cannot safely accept).
    // Actual:   ACCEPTED (vacuous pass through empty extraction + EvidenceCheck).
    // Fix:      parseChecks() should require at least one non-evidence check, or
    //           RecordBuilder should treat "only EvidenceCheck, zero fields
    //           extracted" as a failure.
    // -------------------------------------------------------------------------
    @Test
    void ar4_empty_checks_yaml_accepts_any_document() throws Exception {
        // Transformation with zero domain checks
        MvcResult pr = mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"AR4 Project\",\"cloudPolicy\":\"local\"}"))
                .andExpect(status().isCreated()).andReturn();
        long projectId = id(pr);

        MvcResult tr = mockMvc.perform(post("/api/v1/projects/{id}/transformations", projectId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"No Checks\",\"definition\":"
                                + objectMapper.writeValueAsString("checks: []") + "}"))
                .andExpect(status().isCreated()).andReturn();
        long transformationId = id(tr);

        // Empty mapping — no fields extracted
        MvcResult mr = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", transformationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"definition\":"
                                + objectMapper.writeValueAsString("fields: []") + "}"))
                .andExpect(status().isCreated()).andReturn();
        long mappingId = id(mr);

        mockMvc.perform(post("/api/v1/mappings/{id}/submit", mappingId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("READY_FOR_VALIDATION"));

        mockMvc.perform(post("/api/v1/mappings/{id}/validate", mappingId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("VALIDATED"));

        // Upload any document
        MockMultipartFile file = new MockMultipartFile(
                "file", "ar4.txt", "text/plain",
                "This document has no structured fields at all.\n".getBytes());
        MvcResult docResult = mockMvc.perform(
                multipart("/api/v1/projects/{id}/documents", projectId).file(file))
                .andExpect(status().isCreated()).andReturn();
        long docId = id(docResult);

        MvcResult processResult = mockMvc.perform(
                post("/api/v1/documents/{id}/process", docId)
                        .param("transformationId", String.valueOf(transformationId)))
                .andExpect(status().isOk()).andReturn();

        Map<String, Object> record = json(processResult);

        // FAILS: status is ACCEPTED even though zero domain checks ran.
        // A transformation with only EvidenceCheck on an empty extraction should
        // produce REVIEW, not silently ACCEPT every document.
        assertThat(record.get("status"))
                .as("zero-field empty-checks mapping must not produce ACCEPTED")
                .isEqualTo("REVIEW");
    }

    // -------------------------------------------------------------------------
    // AR5 — MappingController.validateMapping() skips lifecycle state check
    //
    // The spec (DOCFLOW_SPEC.md) requires DRAFT → READY_FOR_VALIDATION
    // (seenCount ≥ 2) → VALIDATED.  validateMapping() unconditionally sets
    // state = "VALIDATED" regardless of the current state or seenCount.
    // A brand-new DRAFT mapping with an empty or malformed definition can be
    // immediately VALIDATED and then used by DocumentProcessingService.
    //
    // Expected: 409 Conflict (or 400) if mapping is not in READY_FOR_VALIDATION.
    // Actual:   200 VALIDATED.
    // Fix:      validateMapping() must check that state == READY_FOR_VALIDATION
    //           before transitioning; return 409 otherwise.
    // -------------------------------------------------------------------------
    @Test
    void ar5_validate_mapping_bypasses_lifecycle_state_check() throws Exception {
        MvcResult pr = mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"AR5 Project\",\"cloudPolicy\":\"local\"}"))
                .andExpect(status().isCreated()).andReturn();
        long projectId = id(pr);

        MvcResult tr = mockMvc.perform(post("/api/v1/projects/{id}/transformations", projectId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Lifecycle Test\"}"))
                .andExpect(status().isCreated()).andReturn();
        long transformationId = id(tr);

        // Brand-new DRAFT mapping, never seen on any real document, seenCount == 0
        MvcResult mr = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", transformationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"definition\":\"{}\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("DRAFT")).andReturn();
        long mappingId = id(mr);

        // FAILS: validate endpoint returns 200 VALIDATED.
        // Per spec it must refuse (409) because mapping is still DRAFT / seenCount < 2.
        mockMvc.perform(post("/api/v1/mappings/{id}/validate", mappingId))
                .andExpect(status().isConflict());
    }

    // -------------------------------------------------------------------------
    // AR6 — EvidenceCheck skips list-valued fields; no ItemEvidenceCheck exists
    //
    // EvidenceCheck explicitly skips List<FieldValue> fields with the comment
    // "individual items are checked via LineItemsCheck."  But LineItemsCheck
    // only verifies arithmetic (qty × unit_price == amount); it never confirms
    // that any item sub-field value actually appears on its cited document line.
    // No ItemEvidenceCheck class exists in the codebase.
    //
    // Result: a document whose line-item rows were fabricated or mis-extracted
    // passes both EvidenceCheck and LineItemsCheck if the arithmetic is correct,
    // regardless of whether the values appear in the document.
    //
    // Expected: EvidenceCheck (or a dedicated ItemEvidenceCheck) must FAIL when
    //           a list field's value does not appear on the cited line.
    // Actual:   CheckResult.pass — the list field is silently skipped.
    // Fix:      Add ItemEvidenceCheck, or extend EvidenceCheck to recurse into
    //           list items.
    // -------------------------------------------------------------------------
    @Test
    void ar6_evidence_check_skips_list_field_values() {
        // Document: only one item line "Widget 2 pcs @ 5.00 = 10.00"
        DocumentText doc = DocumentText.of(
                "Invoice\nWidget 2 pcs @ 5.00 = 10.00",
                DocumentText.TextSource.TEXT_LAYER, 1);

        // Build an extraction with a list field whose items have lineNo=2
        // but values that do NOT appear on line 2.
        FieldValue fakeQty    = new FieldValue("qty",        new BigDecimal("99"), "99",   2);
        FieldValue fakePrice  = new FieldValue("unit_price", new BigDecimal("0.01"), "0.01", 2);
        FieldValue fakeAmount = new FieldValue("amount",     new BigDecimal("0.99"), "0.99", 2);
        FieldValue fakeItem   = new FieldValue("item_0",
                List.of(fakeQty, fakePrice, fakeAmount), null, 2);

        Map<String, FieldValue> fields = new LinkedHashMap<>();
        fields.put("lines", new FieldValue("lines", List.of(fakeItem), null, 2));

        ExtractionResult extraction = new ExtractionResult(fields, List.of(), ProcessingPath.AI);
        EvidenceCheck check = new EvidenceCheck();

        CheckResult result = check.evaluate(extraction, doc);

        // FAILS: result is PASS because EvidenceCheck skips the list field entirely.
        // A correct implementation would detect that "99", "0.01", "0.99" do not
        // appear on line 2 and return FAIL.
        assertThat(result.passed())
                .as("EvidenceCheck must FAIL when list item values are absent from cited line")
                .isFalse();
    }

    // -------------------------------------------------------------------------
    // AR7 — EvidenceCheck silently skips a field whose value is null but lineNo > 0
    //
    // FieldValue with value == null means the field was "found" in the document
    // (the anchor matched) but no value could be extracted.  EvidenceCheck
    // contains `if (value == null) continue;` — it skips such fields regardless
    // of their lineNo.
    //
    // This creates a gap: an extractor can produce a FieldValue(name, null,
    // rawText="", lineNo=5) and EvidenceCheck will not challenge it.  If a
    // downstream check (e.g. RequiredCheck) is absent, the null field passes
    // silently all the way to ACCEPTED.
    //
    // Expected: EvidenceCheck must FAIL when lineNo > 0 but value is null
    //           (the citation exists but no value is grounded — cannot verify).
    // Actual:   CheckResult.pass.
    // Fix:      Treat (lineNo > 0 && value == null) as "field cited but not
    //           extracted — cannot verify" → FAIL (Rule 2: cannot evaluate = fails).
    // -------------------------------------------------------------------------
    @Test
    void ar7_evidence_check_passes_on_null_value_with_grounded_line() {
        DocumentText doc = DocumentText.of(
                "Invoice\nTotal: ???",
                DocumentText.TextSource.TEXT_LAYER, 1);

        // Field has a valid lineNo but null value — extractor found the anchor but
        // could not parse the value.
        FieldValue nullValGrounded = new FieldValue("total", null, "", 2);
        Map<String, FieldValue> fields = Map.of("total", nullValGrounded);
        ExtractionResult extraction = new ExtractionResult(fields, List.of(), ProcessingPath.AI);

        EvidenceCheck check = new EvidenceCheck();
        CheckResult result = check.evaluate(extraction, doc);

        // FAILS: result is PASS because EvidenceCheck skips null values.
        // A correct implementation must FAIL when lineNo > 0 but value is null:
        // the citation exists yet nothing was extracted — this cannot be verified.
        assertThat(result.passed())
                .as("EvidenceCheck must FAIL when lineNo > 0 but extracted value is null")
                .isFalse();
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /** Builds project → transformation (SumCheck: subtotal+vat=total) → validated mapping. */
    @SuppressWarnings("unchecked")
    private long[] setupSumCheckPipeline() throws Exception {
        MvcResult pr = mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"AR2 Pipeline\",\"cloudPolicy\":\"local\"}"))
                .andExpect(status().isCreated()).andReturn();
        long projectId = id(pr);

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
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("READY_FOR_VALIDATION"));

        mockMvc.perform(post("/api/v1/mappings/{id}/validate", mappingId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("VALIDATED"));

        return new long[]{projectId, transformationId};
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> json(MvcResult result) throws Exception {
        return objectMapper.readValue(result.getResponse().getContentAsString(), Map.class);
    }

    @SuppressWarnings("unchecked")
    private long id(MvcResult result) throws Exception {
        Map<String, Object> body = objectMapper.readValue(
                result.getResponse().getContentAsString(), Map.class);
        return ((Number) body.get("id")).longValue();
    }
}
