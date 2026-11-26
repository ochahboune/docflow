package io.docflow.app.storage.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "layout")
public class LayoutEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transformation_id", nullable = false)
    private TransformationEntity transformation;

    @Column(name = "identity_key")
    private String identityKey;

    @Column(nullable = false, length = 30)
    private String state = "DRAFT";

    @Column(name = "seen_count", nullable = false)
    private int seenCount = 0;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    @OneToMany(mappedBy = "layout", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<MappingEntity> mappings = new ArrayList<>();

    public LayoutEntity() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public TransformationEntity getTransformation() { return transformation; }
    public void setTransformation(TransformationEntity transformation) { this.transformation = transformation; }

    public String getIdentityKey() { return identityKey; }
    public void setIdentityKey(String identityKey) { this.identityKey = identityKey; }

    public String getState() { return state; }
    public void setState(String state) { this.state = state; }

    public int getSeenCount() { return seenCount; }
    public void setSeenCount(int seenCount) { this.seenCount = seenCount; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public List<MappingEntity> getMappings() { return mappings; }
    public void setMappings(List<MappingEntity> mappings) { this.mappings = mappings; }
}
