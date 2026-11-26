package io.docflow.app.storage.repository;

import io.docflow.app.storage.entity.ReferenceRowEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ReferenceRowRepository extends JpaRepository<ReferenceRowEntity, Long> {
    List<ReferenceRowEntity> findByTableIdOrderByRowIndex(Long tableId);
}
