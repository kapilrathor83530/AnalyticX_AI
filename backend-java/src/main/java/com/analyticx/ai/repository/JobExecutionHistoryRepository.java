package com.analyticx.ai.repository;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import com.analyticx.ai.domain.JobExecutionHistoryEntity;

public interface JobExecutionHistoryRepository extends JpaRepository<JobExecutionHistoryEntity, Long> {
    List<JobExecutionHistoryEntity> findByJobIdOrderByRecordedAtAsc(String jobId);
}
