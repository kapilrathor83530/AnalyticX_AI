package com.analyticx.ai.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import com.analyticx.ai.domain.AnalysisJobEntity;
import com.analyticx.ai.domain.JobState;

public interface AnalysisJobRepository extends JpaRepository<AnalysisJobEntity, String> {
    Optional<AnalysisJobEntity> findFirstByIdempotencyKeyAndStateIn(String idempotencyKey, Collection<JobState> states);
    List<AnalysisJobEntity> findByStateIn(Collection<JobState> states);
    long countByStateIn(Collection<JobState> states);
    Page<AnalysisJobEntity> findByOwnerUserIdOrderByCreatedAtDesc(String ownerUserId, Pageable pageable);
    Page<AnalysisJobEntity> findByDatasetIdAndOwnerUserIdOrderByCreatedAtDesc(Long datasetId, String ownerUserId, Pageable pageable);
}
