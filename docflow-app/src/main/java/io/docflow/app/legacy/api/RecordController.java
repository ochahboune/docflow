package io.docflow.app.legacy.api;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.app.legacy.api.dto.ApproveRequest;
import io.docflow.app.legacy.api.dto.RecordPatchRequest;
import io.docflow.app.storage.entity.RecordEntity;
import io.docflow.app.storage.repository.DocumentRepository;
import io.docflow.app.storage.repository.RecordRepository;
import io.docflow.app.storage.service.RecordApprovalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@ConditionalOnProperty(name = "docflow.legacy.enabled", havingValue = "true")
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Records", description = "Extracted record management and review")
public class RecordController {

    private final RecordRepository recordRepository;
    private final DocumentRepository documentRepository;
    private final RecordApprovalService approvalService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public RecordController(RecordRepository recordRepository,
                            DocumentRepository documentRepository,
                            RecordApprovalService approvalService) {
        this.recordRepository = recordRepository;
        this.documentRepository = documentRepository;
        this.approvalService = approvalService;
    }

    @GetMapping("/projects/{id}/records")
    @Operation(summary = "List records for a project, optionally filtered by status")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<Map<String, Object>>> listProjectRecords(
            @PathVariable Long id,
            @RequestParam(required = false) String status) {
        List<RecordEntity> records = status != null
            ? recordRepository.findByDocumentProjectIdAndStatus(id, status)
            : recordRepository.findAll().stream()
                .filter(r -> id.equals(r.getDocument().getProject().getId()))
                .toList();
        return ResponseEntity.ok(records.stream().map(this::toMap).toList());
    }

    @GetMapping("/documents/{id}/record")
    @Operation(summary = "Get the record for a document")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> getRecord(@PathVariable Long id) {
        if (!documentRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        return recordRepository.findByDocumentId(id)
            .map(r -> ResponseEntity.ok(toMap(r)))
            .orElse(ResponseEntity.notFound().build());
    }

    @PatchMapping("/records/{id}")
    @Operation(summary = "Apply corrections to a record")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> patchRecord(@PathVariable Long id,
                                                           @RequestBody RecordPatchRequest req) {
        return recordRepository.findById(id).map(r -> {
            Map<String, String> corrections = req.getCorrections();
            if (corrections != null && !corrections.isEmpty()) {
                try {
                    Map<String, Object> data = new LinkedHashMap<>();
                    if (r.getDataJson() != null && !r.getDataJson().isBlank()) {
                        data.putAll(objectMapper.readValue(r.getDataJson(),
                            new TypeReference<Map<String, Object>>() {}));
                    }
                    data.putAll(corrections);
                    r.setDataJson(objectMapper.writeValueAsString(data));
                } catch (Exception e) {
                    return ResponseEntity.internalServerError().<Map<String, Object>>build();
                }
            }
            return ResponseEntity.ok(toMap(recordRepository.save(r)));
        }).orElse(ResponseEntity.notFound().build());
    }

    /**
     * Approve a record.
     *
     * Re-runs all domain checks on the record's current (possibly corrected) data.
     * - All checks pass → 200 ACCEPTED
     * - Any check fails, no override requested → 409 with failingChecks list
     * - override=true + non-empty reason + permission → 200 APPROVED_OVERRIDE + audit row
     * - override=true + empty reason → 400
     * - override=true + no project permission → 403
     */
    @PostMapping("/records/{id}/approve")
    @Operation(summary = "Approve a record after re-running all domain checks")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> approveRecord(
            @PathVariable Long id,
            @RequestBody(required = false) ApproveRequest req,
            Authentication auth) {

        boolean override = req != null && Boolean.TRUE.equals(req.getOverride());
        String reason = req != null ? req.getReason() : null;

        RecordApprovalService.ApprovalResult result = approvalService.approve(id, override, reason, auth);

        return switch (result) {
            case RecordApprovalService.ApprovalResult.Accepted a ->
                ResponseEntity.ok(toMap(a.record()));
            case RecordApprovalService.ApprovalResult.Overridden o ->
                ResponseEntity.ok(toMap(o.record()));
            case RecordApprovalService.ApprovalResult.ChecksFailed f ->
                ResponseEntity.status(409).body(Map.of("failingChecks", f.failures()));
            case RecordApprovalService.ApprovalResult.Rejected r ->
                ResponseEntity.status(r.httpStatus()).body(Map.of("message", r.message()));
        };
    }

    @PostMapping("/records/{id}/reject")
    @Operation(summary = "Reject a record")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> rejectRecord(@PathVariable Long id) {
        return recordRepository.findById(id).map(r -> {
            r.setStatus("REJECTED");
            r.setReviewedAt(LocalDateTime.now());
            return ResponseEntity.ok(toMap(recordRepository.save(r)));
        }).orElse(ResponseEntity.notFound().build());
    }

    private Map<String, Object> toMap(RecordEntity r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("documentId", r.getDocument().getId());
        m.put("fileName", r.getDocument().getFileName());
        m.put("status", r.getStatus());
        m.put("dataJson", r.getDataJson());
        m.put("checksJson", r.getChecksJson());
        m.put("path", r.getPath());
        m.put("complianceStatus", r.getComplianceStatus());
        m.put("createdAt", r.getCreatedAt());
        m.put("reviewedAt", r.getReviewedAt());
        m.put("overrideReason", r.getOverrideReason());
        return m;
    }
}
