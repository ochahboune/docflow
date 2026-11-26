package io.docflow.app.storage.repository;

import io.docflow.app.storage.entity.RecordEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface RecordRepository extends JpaRepository<RecordEntity, Long> {
    Optional<RecordEntity> findByDocumentId(Long documentId);
    List<RecordEntity> findByDocumentProjectIdAndStatus(Long projectId, String status);
    List<RecordEntity> findByDocumentTransformationIdAndStatus(Long transformationId, String status);
    List<RecordEntity> findByDocumentProjectIdAndStatusIn(Long projectId, List<String> statuses);
    List<RecordEntity> findByDocumentTransformationIdAndStatusIn(Long transformationId, List<String> statuses);
}
