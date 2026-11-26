package io.docflow.app.storage.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "project_member")
public class ProjectMemberEntity {

    @EmbeddedId
    private ProjectMemberId id = new ProjectMemberId();

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("projectId")
    @JoinColumn(name = "project_id")
    private ProjectEntity project;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("userId")
    @JoinColumn(name = "user_id")
    private AppUserEntity user;

    @Column(nullable = false, length = 20)
    private String role = "OPERATOR";

    public ProjectMemberEntity() {}

    public ProjectMemberId getId() { return id; }
    public void setId(ProjectMemberId id) { this.id = id; }

    public ProjectEntity getProject() { return project; }
    public void setProject(ProjectEntity project) { this.project = project; }

    public AppUserEntity getUser() { return user; }
    public void setUser(AppUserEntity user) { this.user = user; }

    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }

    @Embeddable
    public static class ProjectMemberId implements java.io.Serializable {
        @Column(name = "project_id")
        private Long projectId;

        @Column(name = "user_id")
        private Long userId;

        public ProjectMemberId() {}

        public Long getProjectId() { return projectId; }
        public void setProjectId(Long projectId) { this.projectId = projectId; }

        public Long getUserId() { return userId; }
        public void setUserId(Long userId) { this.userId = userId; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ProjectMemberId)) return false;
            ProjectMemberId that = (ProjectMemberId) o;
            return java.util.Objects.equals(projectId, that.projectId) &&
                   java.util.Objects.equals(userId, that.userId);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(projectId, userId);
        }
    }
}
