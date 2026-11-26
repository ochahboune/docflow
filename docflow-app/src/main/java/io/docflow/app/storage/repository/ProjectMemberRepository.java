package io.docflow.app.storage.repository;

import io.docflow.app.storage.entity.ProjectMemberEntity;
import io.docflow.app.storage.entity.ProjectMemberEntity.ProjectMemberId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ProjectMemberRepository extends JpaRepository<ProjectMemberEntity, ProjectMemberId> {
}
