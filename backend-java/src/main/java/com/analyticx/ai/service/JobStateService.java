package com.analyticx.ai.service;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.analyticx.ai.domain.AnalysisJobEntity;
import com.analyticx.ai.domain.AnalysisResultEntity;
import com.analyticx.ai.domain.JobExecutionHistoryEntity;
import com.analyticx.ai.domain.JobState;
import com.analyticx.ai.dto.JobEventPayload;
import com.analyticx.ai.exception.ResourceNotFoundException;
import com.analyticx.ai.repository.AnalysisJobRepository;
import com.analyticx.ai.repository.AnalysisResultRepository;
import com.analyticx.ai.repository.JobExecutionHistoryRepository;

@Service
public class JobStateService {

    private final AnalysisJobRepository jobRepository;
    private final JobExecutionHistoryRepository historyRepository;
    private final AnalysisResultRepository resultRepository;
    private final JobEventPublisher eventPublisher;
    private final TransactionTemplate txTemplate;
    private final ConcurrentHashMap<String, Object> jobLocks = new ConcurrentHashMap<>();

    public JobStateService(
        AnalysisJobRepository jobRepository,
        JobExecutionHistoryRepository historyRepository,
        AnalysisResultRepository resultRepository,
        JobEventPublisher eventPublisher,
        PlatformTransactionManager txManager
    ) {
        this.jobRepository = jobRepository;
        this.historyRepository = historyRepository;
        this.resultRepository = resultRepository;
        this.eventPublisher = eventPublisher;
        this.txTemplate = new TransactionTemplate(txManager);
    }

    private Object lockFor(String jobId) {
        return jobLocks.computeIfAbsent(jobId, k -> new Object());
    }

    @Transactional
    public AnalysisJobEntity createQueuedJob(AnalysisJobEntity job) {
        AnalysisJobEntity saved = jobRepository.save(job);
        recordHistory(saved.getJobId(), null, JobState.QUEUED, 0, "Job accepted into background queue", 0L);
        eventPublisher.publish(toEvent(saved));
        return saved;
    }

    public AnalysisJobEntity transition(
        String jobId,
        JobState toState,
        int progress,
        String stage,
        String errorMessage,
        long durationMs
    ) {
        synchronized (lockFor(jobId)) {
            AnalysisJobEntity committed = txTemplate.execute(status -> {
                AnalysisJobEntity job = jobRepository.findById(jobId)
                    .orElseThrow(() -> new ResourceNotFoundException("Job not found: " + jobId));
                if (job.getState() == JobState.CANCELLED && toState != JobState.CANCELLED) {
                    return job;
                }
                String fromState = job.getState().name();
                job.setState(toState);
                job.setProgress(Math.max(0, Math.min(100, progress)));
                job.setCurrentStage(stage);
                job.setUpdatedAt(Instant.now());
                if (job.getStartedAt() == null && toState != JobState.QUEUED) {
                    job.setStartedAt(Instant.now());
                }
                if (toState.isTerminal()) {
                    job.setCompletedAt(Instant.now());
                }
                if (errorMessage != null) {
                    job.setErrorMessage(errorMessage);
                }
                AnalysisJobEntity saved = jobRepository.save(job);
                recordHistory(jobId, fromState, toState, saved.getProgress(), stage, durationMs);
                return saved;
            });
            if (committed != null) {
                eventPublisher.publish(toEvent(committed));
            }
            return committed;
        }
    }

    public int incrementAttempt(String jobId) {
        synchronized (lockFor(jobId)) {
            Integer result = txTemplate.execute(status -> {
                AnalysisJobEntity job = jobRepository.findById(jobId)
                    .orElseThrow(() -> new ResourceNotFoundException("Job not found: " + jobId));
                job.setAttemptCount(job.getAttemptCount() + 1);
                job.setUpdatedAt(Instant.now());
                jobRepository.save(job);
                return job.getAttemptCount();
            });
            return result != null ? result : 1;
        }
    }

    public void saveValidatedResultAndComplete(
        String jobId,
        Long datasetId,
        String schemaFingerprint,
        String resultType,
        String resultJson,
        long durationMs
    ) {
        synchronized (lockFor(jobId)) {
            AnalysisJobEntity committed = txTemplate.execute(status -> {
                AnalysisJobEntity job = jobRepository.findById(jobId)
                    .orElseThrow(() -> new ResourceNotFoundException("Job not found: " + jobId));
                if (job.getState() == JobState.CANCELLED) {
                    return null;
                }
                AnalysisResultEntity entity = resultRepository.findByJobId(jobId).orElseGet(AnalysisResultEntity::new);
                entity.setJobId(jobId);
                entity.setDatasetId(datasetId);
                entity.setSchemaFingerprint(schemaFingerprint);
                entity.setResultType(resultType);
                entity.setResultJson(resultJson);
                entity.setValidated(true);
                resultRepository.save(entity);

                String fromState = job.getState().name();
                job.setState(JobState.COMPLETED);
                job.setProgress(100);
                job.setCurrentStage("Analysis validated and saved");
                job.setUpdatedAt(Instant.now());
                job.setCompletedAt(Instant.now());
                AnalysisJobEntity saved = jobRepository.save(job);
                recordHistory(jobId, fromState, JobState.COMPLETED, 100, saved.getCurrentStage(), durationMs);
                return saved;
            });
            if (committed != null) {
                eventPublisher.publish(toEvent(committed));
            }
        }
    }

    @Transactional
    public AnalysisJobEntity resetInterruptedForRecovery(AnalysisJobEntity job) {
        String fromState = job.getState().name();
        job.setState(JobState.QUEUED);
        job.setProgress(0);
        job.setCurrentStage("Recovered after gateway restart; re-queued");
        job.setUpdatedAt(Instant.now());
        AnalysisJobEntity saved = jobRepository.save(job);
        recordHistory(saved.getJobId(), fromState, JobState.QUEUED, 0, saved.getCurrentStage(), 0L);
        return saved;
    }

    public AnalysisJobEntity requeueForRetry(String jobId) {
        synchronized (lockFor(jobId)) {
            AnalysisJobEntity committed = txTemplate.execute(status -> {
                AnalysisJobEntity job = jobRepository.findById(jobId)
                    .orElseThrow(() -> new ResourceNotFoundException("Job not found: " + jobId));
                String fromState = job.getState().name();
                job.setState(JobState.QUEUED);
                job.setProgress(0);
                job.setCurrentStage("Manual retry queued");
                job.setCompletedAt(null);
                job.setErrorMessage(null);
                job.setUpdatedAt(Instant.now());
                AnalysisJobEntity saved = jobRepository.save(job);
                recordHistory(saved.getJobId(), fromState, JobState.QUEUED, 0, saved.getCurrentStage(), 0L);
                return saved;
            });
            if (committed != null) {
                eventPublisher.publish(toEvent(committed));
            }
            return committed;
        }
    }

    public List<JobExecutionHistoryEntity> getHistory(String jobId) {
        return historyRepository.findByJobIdOrderByRecordedAtAsc(jobId);
    }

    public JobEventPayload toEvent(AnalysisJobEntity job) {
        return new JobEventPayload(
            job.getJobId(),
            job.getDatasetId(),
            job.getJobType(),
            job.getState(),
            job.getProgress(),
            job.getCurrentStage(),
            job.getErrorMessage(),
            job.getUpdatedAt()
        );
    }

    private void recordHistory(String jobId, String fromState, JobState toState, int progress, String message, long durationMs) {
        JobExecutionHistoryEntity h = new JobExecutionHistoryEntity();
        h.setJobId(jobId);
        h.setFromState(fromState);
        h.setToState(toState.name());
        h.setProgress(progress);
        h.setMessage(message);
        h.setDurationMs(durationMs);
        historyRepository.save(h);
    }
}
