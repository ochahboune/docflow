package io.docflow.app.storage.entity;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Entity
@Table(name = "record")
public class RecordEntity {

    private static final ObjectMapper INVARIANT_MAPPER = new ObjectMapper();

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_id", nullable = false)
    private DocumentEntity document;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "data_json", columnDefinition = "TEXT")
    private String dataJson;

    @Column(name = "checks_json", columnDefinition = "TEXT")
    private String checksJson;

    @Column(length = 20)
    private String path;

    @Column(name = "compliance_status", length = 20)
    private String complianceStatus;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "reviewed_at")
    private LocalDateTime reviewedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reviewed_by")
    private AppUserEntity reviewedBy;

    @Column(name = "override_reason", columnDefinition = "TEXT")
    private String overrideReason;

    @Column(name = "override_failed_checks_json", columnDefinition = "TEXT")
    private String overrideFailedChecksJson;

    // transient helper — not stored; patch endpoint uses this to signal modification
    @Transient
    private LocalDateTime updatedAt;

    public RecordEntity() {}

    @PrePersist
    @PreUpdate
    private void assertStatusInvariant() {
        if ("ACCEPTED".equals(status)) {
            if (checksJson == null || checksJson.isBlank() || "[]".equals(checksJson.strip())) {
                throw new IllegalStateException(
                    "ACCEPTED record requires non-empty checksJson with at least one check result");
            }
            // All check entries must have passed=true
            try {
                List<Map<String, Object>> checks =
                    INVARIANT_MAPPER.readValue(checksJson, new TypeReference<>() {});
                for (Map<String, Object> c : checks) {
                    if (!Boolean.TRUE.equals(c.get("passed"))) {
                        throw new IllegalStateException(
                            "ACCEPTED record has check '" + c.get("id") + "' with passed="
                            + c.get("passed") + " — status must be REVIEW not ACCEPTED");
                    }
                }
            } catch (IllegalStateException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(
                    "ACCEPTED: cannot parse checksJson to verify invariant", e);
            }
        }
        if ("APPROVED_OVERRIDE".equals(status)) {
            if (overrideReason == null || overrideReason.isBlank()) {
                throw new IllegalStateException(
                    "APPROVED_OVERRIDE record requires a non-empty overrideReason");
            }
        }
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public DocumentEntity getDocument() { return document; }
    public void setDocument(DocumentEntity document) { this.document = document; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getDataJson() { return dataJson; }
    public void setDataJson(String dataJson) { this.dataJson = dataJson; }

    public String getChecksJson() { return checksJson; }
    public void setChecksJson(String checksJson) { this.checksJson = checksJson; }

    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }

    public String getComplianceStatus() { return complianceStatus; }
    public void setComplianceStatus(String complianceStatus) { this.complianceStatus = complianceStatus; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getReviewedAt() { return reviewedAt; }
    public void setReviewedAt(LocalDateTime reviewedAt) { this.reviewedAt = reviewedAt; }

    public AppUserEntity getReviewedBy() { return reviewedBy; }
    public void setReviewedBy(AppUserEntity reviewedBy) { this.reviewedBy = reviewedBy; }

    public String getOverrideReason() { return overrideReason; }
    public void setOverrideReason(String overrideReason) { this.overrideReason = overrideReason; }

    public String getOverrideFailedChecksJson() { return overrideFailedChecksJson; }
    public void setOverrideFailedChecksJson(String overrideFailedChecksJson) { this.overrideFailedChecksJson = overrideFailedChecksJson; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
