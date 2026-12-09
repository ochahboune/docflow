package io.docflow.app.storage.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "mapping")
public class MappingEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "layout_id", nullable = false)
    private LayoutEntity layout;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String definition;

    @Column(nullable = false)
    private int version = 1;

    @Column(nullable = false, length = 30)
    private String state = "DRAFT";

    @Column(name = "failing_fields", length = 1000)
    private String failingFields;

    @Column(name = "correction_rounds", nullable = false)
    private int correctionRounds = 0;

    @Column(name = "generator", length = 30, nullable = false)
    private String generator = "inconnu";

    @Column(name = "extraction_debug_json", columnDefinition = "TEXT")
    private String extractionDebugJson;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    public MappingEntity() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public LayoutEntity getLayout() { return layout; }
    public void setLayout(LayoutEntity layout) { this.layout = layout; }

    public String getDefinition() { return definition; }
    public void setDefinition(String definition) { this.definition = definition; }

    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }

    public String getState() { return state; }
    public void setState(String state) { this.state = state; }

    public String getFailingFields() { return failingFields; }
    public void setFailingFields(String failingFields) { this.failingFields = failingFields; }

    public int getCorrectionRounds() { return correctionRounds; }
    public void setCorrectionRounds(int correctionRounds) { this.correctionRounds = correctionRounds; }

    public String getGenerator() { return generator; }
    public void setGenerator(String generator) { this.generator = generator; }

    public String getExtractionDebugJson() { return extractionDebugJson; }
    public void setExtractionDebugJson(String extractionDebugJson) {
        this.extractionDebugJson = extractionDebugJson;
    }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
