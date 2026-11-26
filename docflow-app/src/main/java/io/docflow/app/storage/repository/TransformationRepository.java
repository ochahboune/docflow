package io.docflow.app.storage.repository;

import io.docflow.app.storage.entity.TransformationEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TransformationRepository extends JpaRepository<TransformationEntity, Long> {
    List<TransformationEntity> findByProjectId(Long projectId);
}
