package io.docflow.app.storage.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "example")
public class ExampleEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transformation_id", nullable = false)
    private TransformationEntity transformation;

    @Column(name = "document_path", nullable = false, length = 1000)
    private String documentPath;

    @Column(name = "expected_json", nullable = false, columnDefinition = "TEXT")
    private String expectedJson;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public ExampleEntity() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public TransformationEntity getTransformation() { return transformation; }
    public void setTransformation(TransformationEntity transformation) { this.transformation = transformation; }

    public String getDocumentPath() { return documentPath; }
    public void setDocumentPath(String documentPath) { this.documentPath = documentPath; }

    public String getExpectedJson() { return expectedJson; }
    public void setExpectedJson(String expectedJson) { this.expectedJson = expectedJson; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
