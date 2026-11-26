package io.docflow.app.storage.repository;

import io.docflow.app.storage.entity.ApiCallLogEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ApiCallLogRepository extends JpaRepository<ApiCallLogEntity, Long> {
}
