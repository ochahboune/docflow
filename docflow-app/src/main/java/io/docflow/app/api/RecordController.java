package io.docflow.app.api;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Records", description = "Extracted record management and review")
public class RecordController {

    private final RecordRepository recordRepository;
    private final DocumentRepository documentRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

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
            // AR3: merge corrections into data_json and persist them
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

    @PostMapping("/records/{id}/approve")
    @Operation(summary = "Approve a record — only succeeds if all stored checks pass")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> approveRecord(@PathVariable Long id) {
        return recordRepository.findById(id).map(r -> {
            // AR2: refuse to approve when any stored check is failing.
            // Re-running the full pipeline is not needed; we verify the stored check results.
            if (hasFailingCheck(r.getChecksJson())) {
                // Return the record as-is (status unchanged) to signal refusal
                return ResponseEntity.ok(toMap(r));
            }
            r.setStatus("ACCEPTED");
            r.setReviewedAt(LocalDateTime.now());
            return ResponseEntity.ok(toMap(recordRepository.save(r)));
        }).orElse(ResponseEntity.notFound().build());
    }

    /** Returns true if the checksJson contains at least one failed check. */
    @SuppressWarnings("unchecked")
    private boolean hasFailingCheck(String checksJson) {
        if (checksJson == null || checksJson.isBlank() || "[]".equals(checksJson.strip())) {
            return false;
        }
        try {
            List<Map<String, Object>> checks = objectMapper.readValue(checksJson,
                new TypeReference<List<Map<String, Object>>>() {});
            return checks.stream().anyMatch(c -> Boolean.FALSE.equals(c.get("passed")));
        } catch (Exception e) {
            return true; // cannot parse → assume failing to be safe
        }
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
