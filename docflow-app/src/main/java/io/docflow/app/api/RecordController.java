package io.docflow.app.api;

import io.docflow.app.api.dto.RecordPatchRequest;
import io.docflow.app.storage.entity.RecordEntity;
import io.docflow.app.storage.repository.DocumentRepository;
import io.docflow.app.storage.repository.RecordRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Records", description = "Extracted record management and review")
public class RecordController {

    private final RecordRepository recordRepository;
    private final DocumentRepository documentRepository;

    public RecordController(RecordRepository recordRepository,
                            DocumentRepository documentRepository) {
        this.recordRepository = recordRepository;
        this.documentRepository = documentRepository;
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
            // In a real implementation, corrections would be applied to data_json
            // and stored in the correction table. For now, record the patch time.
            r.setUpdatedAt(LocalDateTime.now());
            return ResponseEntity.ok(toMap(recordRepository.save(r)));
        }).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/records/{id}/approve")
    @Operation(summary = "Approve a record")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> approveRecord(@PathVariable Long id) {
        return recordRepository.findById(id).map(r -> {
            r.setStatus("ACCEPTED");
            r.setReviewedAt(LocalDateTime.now());
            return ResponseEntity.ok(toMap(recordRepository.save(r)));
        }).orElse(ResponseEntity.notFound().build());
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
        m.put("status", r.getStatus());
        m.put("dataJson", r.getDataJson());
        m.put("checksJson", r.getChecksJson());
        m.put("path", r.getPath());
        m.put("complianceStatus", r.getComplianceStatus());
        m.put("createdAt", r.getCreatedAt());
        m.put("reviewedAt", r.getReviewedAt());
        return m;
    }
}
