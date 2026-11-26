package io.docflow.app.storage.repository;

import io.docflow.app.storage.entity.MappingEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface MappingRepository extends JpaRepository<MappingEntity, Long> {
    List<MappingEntity> findByLayoutId(Long layoutId);
}
