package io.docflow.app.storage.repository;

import io.docflow.app.storage.entity.LayoutEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface LayoutRepository extends JpaRepository<LayoutEntity, Long> {
    List<LayoutEntity> findByTransformationId(Long transformationId);
}
