package io.docflow.app.storage.repository;

import io.docflow.app.storage.entity.ExampleEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ExampleRepository extends JpaRepository<ExampleEntity, Long> {
    List<ExampleEntity> findByTransformationId(Long transformationId);
    long countByTransformationId(Long transformationId);
}
