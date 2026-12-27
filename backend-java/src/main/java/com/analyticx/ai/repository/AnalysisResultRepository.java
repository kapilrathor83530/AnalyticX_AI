package com.analyticx.ai.repository;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import com.analyticx.ai.domain.AnalysisResultEntity;

public interface AnalysisResultRepository extends JpaRepository<AnalysisResultEntity, Long> {
    Optional<AnalysisResultEntity> findByJobId(String jobId);
    Optional<AnalysisResultEntity> findFirstByDatasetIdAndResultTypeOrderByCreatedAtDesc(Long datasetId, String resultType);
}
