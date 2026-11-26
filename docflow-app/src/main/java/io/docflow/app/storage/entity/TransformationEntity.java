package io.docflow.app.storage.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "transformation")
public class TransformationEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", nullable = false)
    private ProjectEntity project;

    @Column(nullable = false)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(columnDefinition = "TEXT")
    private String definition;

    @Column(name = "review_policy", nullable = false, length = 20)
    private String reviewPolicy = "review";

    @Column(nullable = false)
    private int version = 1;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    @OneToMany(mappedBy = "transformation", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<ExampleEntity> examples = new ArrayList<>();

    @OneToMany(mappedBy = "transformation", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<LayoutEntity> layouts = new ArrayList<>();

    public TransformationEntity() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public ProjectEntity getProject() { return project; }
    public void setProject(ProjectEntity project) { this.project = project; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getDefinition() { return definition; }
    public void setDefinition(String definition) { this.definition = definition; }

    public String getReviewPolicy() { return reviewPolicy; }
    public void setReviewPolicy(String reviewPolicy) { this.reviewPolicy = reviewPolicy; }

    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public List<ExampleEntity> getExamples() { return examples; }
    public void setExamples(List<ExampleEntity> examples) { this.examples = examples; }

    public List<LayoutEntity> getLayouts() { return layouts; }
    public void setLayouts(List<LayoutEntity> layouts) { this.layouts = layouts; }
}
