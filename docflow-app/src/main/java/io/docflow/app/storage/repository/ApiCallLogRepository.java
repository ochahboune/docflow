package io.docflow.app.storage.repository;

import io.docflow.app.storage.entity.ApiCallLogEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;

@Repository
public interface ApiCallLogRepository extends JpaRepository<ApiCallLogEntity, Long> {

    List<ApiCallLogEntity> findAllByOrderByCalledAtDesc(Pageable pageable);

    @Query("SELECT COALESCE(SUM(e.costUsd), 0) FROM ApiCallLogEntity e")
    BigDecimal sumCostUsd();

    @Query("SELECT COALESCE(SUM(e.promptTokens), 0) FROM ApiCallLogEntity e")
    long sumPromptTokens();

    @Query("SELECT COALESCE(SUM(e.outputTokens), 0) FROM ApiCallLogEntity e")
    long sumOutputTokens();
}
