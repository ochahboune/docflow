package io.docflow.app.storage.repository;

import io.docflow.app.storage.entity.ReferenceTableEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ReferenceTableRepository extends JpaRepository<ReferenceTableEntity, Long> {
    List<ReferenceTableEntity> findByProjectId(Long projectId);
}
