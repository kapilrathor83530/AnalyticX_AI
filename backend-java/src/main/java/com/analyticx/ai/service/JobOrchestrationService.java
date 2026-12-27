package com.analyticx.ai.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.analyticx.ai.config.AnalyticxProperties;
import com.analyticx.ai.domain.AnalysisJobEntity;
import com.analyticx.ai.domain.AnalysisResultEntity;
import com.analyticx.ai.domain.JobExecutionHistoryEntity;
import com.analyticx.ai.domain.JobState;
import com.analyticx.ai.dto.JobStatusResponse;
import com.analyticx.ai.dto.JobSubmissionRequest;
import com.analyticx.ai.exception.ApiException;
import com.analyticx.ai.exception.ResourceNotFoundException;
import com.analyticx.ai.infra.JobDispatcher;
import com.analyticx.ai.repository.AnalysisJobRepository;
import com.analyticx.ai.repository.AnalysisResultRepository;
import com.analyticx.ai.security.GatewayPrincipal;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;

@Service
public class JobOrchestrationService {

    private static final Logger log = LoggerFactory.getLogger(JobOrchestrationService.class);
    private static final Set<JobState> ACTIVE_STATES = Set.of(
        JobState.QUEUED, JobState.VALIDATING, JobState.PROFILING, JobState.CLEANING,
        JobState.ANALYZING, JobState.AI_PROCESSING, JobState.GENERATING_VISUALIZATIONS
    );

    private final AnalysisJobRepository jobRepository;
    private final AnalysisResultRepository resultRepository;
    private final JobStateService jobStateService;
    private final JobDispatcher jobDispatcher;
    private final JobEventPublisher eventPublisher;
    private final DatasetOrchestrationService datasetOrchestrationService;
    private final AuditService auditService;
    private final AnalyticxProperties properties;
    private final ObjectMapper objectMapper;

    public JobOrchestrationService(
        AnalysisJobRepository jobRepository,
        AnalysisResultRepository resultRepository,
        JobStateService jobStateService,
        JobDispatcher jobDispatcher,
        JobEventPublisher eventPublisher,
        DatasetOrchestrationService datasetOrchestrationService,
        AuditService auditService,
        AnalyticxProperties properties,
        ObjectMapper objectMapper
    ) {
        this.jobRepository = jobRepository;
        this.resultRepository = resultRepository;
        this.jobStateService = jobStateService;
        this.jobDispatcher = jobDispatcher;
        this.eventPublisher = eventPublisher;
        this.datasetOrchestrationService = datasetOrchestrationService;
        this.auditService = auditService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedJobs() {
        try {
            List<AnalysisJobEntity> interrupted = jobRepository.findByStateIn(ACTIVE_STATES);
            for (AnalysisJobEntity job : interrupted) {
                if (job.getState().isInterruptedActiveState()) {
                    job = jobStateService.resetInterruptedForRecovery(job);
                }
                try {
                    jobDispatcher.dispatch(job.getJobId(), job.getPriority());
                    log.info("Recovered and re-dispatched jobId={} datasetId={}", job.getJobId(), job.getDatasetId());
                } catch (Exception ex) {
                    log.warn("Could not dispatch recovered jobId={}: {}", job.getJobId(), ex.getMessage());
                }
            }
        } catch (Exception ex) {
            log.warn("Startup interrupted-job recovery skipped: {}", ex.getMessage());
        }
    }

    public JobStatusResponse submitJob(JobSubmissionRequest request, GatewayPrincipal principal) {
        String ownerUserId = principal != null ? principal.userId() : "anonymous";
        datasetOrchestrationService.assertDatasetAccess(request.datasetId(), principal);

        String jobType = request.jobType().trim().toUpperCase();
        String idempotencyKey = (request.idempotencyKey() != null && !request.idempotencyKey().isBlank())
            ? request.idempotencyKey().trim()
            : ownerUserId + ":" + request.datasetId() + ":" + jobType;

        var existing = jobRepository.findFirstByIdempotencyKeyAndStateIn(idempotencyKey, ACTIVE_STATES);
        if (existing.isPresent()) {
            return toResponse(existing.get(), true);
        }

        AnalysisJobEntity job = new AnalysisJobEntity();
        job.setJobId("job_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        job.setIdempotencyKey(idempotencyKey);
        job.setDatasetId(request.datasetId());
        job.setOwnerUserId(ownerUserId);
        job.setJobType(jobType);
        job.setState(JobState.QUEUED);
        job.setProgress(0);
        job.setCurrentStage("Queued for background execution");
        job.setPriority(request.resolvedPriority());
        job.setMaxAttempts(properties.getConcurrency().getJobRetryMaxAttempts());
        if (request.options() != null && !request.options().isEmpty()) {
            try {
                job.setRequestPayload(objectMapper.writeValueAsString(request.options()));
            } catch (Exception ignore) {}
        }

        AnalysisJobEntity saved = jobStateService.createQueuedJob(job);
        try {
            jobDispatcher.dispatch(saved.getJobId(), saved.getPriority());
        } catch (RuntimeException ex) {
            jobStateService.transition(saved.getJobId(), JobState.FAILED, 0, ex.getMessage(), ex.getMessage(), 0L);
            throw ex;
        }

        auditService.record(ownerUserId, "JOB_SUBMITTED", "JOB", saved.getJobId(), 202,
            "type=" + jobType + ", datasetId=" + request.datasetId());
        return toResponse(saved, false);
    }

    public JobStatusResponse getJobStatus(String jobId, GatewayPrincipal principal) {
        AnalysisJobEntity job = loadOwnedJob(jobId, principal);
        return toResponse(job, false);
    }

    public Page<JobStatusResponse> listJobs(Long datasetId, GatewayPrincipal principal, int page, int size) {
        String userId = principal != null ? principal.userId() : "anonymous";
        PageRequest pageable = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        Page<AnalysisJobEntity> jobs = datasetId != null
            ? jobRepository.findByDatasetIdAndOwnerUserIdOrderByCreatedAtDesc(datasetId, userId, pageable)
            : jobRepository.findByOwnerUserIdOrderByCreatedAtDesc(userId, pageable);
        return jobs.map(j -> toResponse(j, false));
    }

    public JobStatusResponse cancelJob(String jobId, GatewayPrincipal principal) {
        AnalysisJobEntity job = loadOwnedJob(jobId, principal);
        if (job.getState().isTerminal()) {
            return toResponse(job, false);
        }
        AnalysisJobEntity cancelled = jobStateService.transition(
            jobId, JobState.CANCELLED, job.getProgress(), "Cancelled by user", "Cancelled", 0L);
        auditService.record(principal != null ? principal.userId() : "anonymous",
            "JOB_CANCELLED", "JOB", jobId, 200, "cancelled");
        return toResponse(cancelled, false);
    }

    public JobStatusResponse retryJob(String jobId, GatewayPrincipal principal) {
        AnalysisJobEntity job = loadOwnedJob(jobId, principal);
        if (job.getState() != JobState.FAILED && job.getState() != JobState.CANCELLED) {
            throw new ApiException(HttpStatus.CONFLICT, "JOB_NOT_RETRYABLE",
                "Only FAILED or CANCELLED jobs can be retried.");
        }
        AnalysisJobEntity requeued = jobStateService.requeueForRetry(jobId);
        jobDispatcher.dispatch(requeued.getJobId(), requeued.getPriority());
        return toResponse(requeued, false);
    }

    public Map<String, Object> getJobResult(String jobId, GatewayPrincipal principal) {
        AnalysisJobEntity job = loadOwnedJob(jobId, principal);
        if (job.getState() != JobState.COMPLETED) {
            throw new ApiException(HttpStatus.CONFLICT, "JOB_NOT_COMPLETED",
                "Job result is not ready yet. Current state: " + job.getState());
        }
        AnalysisResultEntity result = resultRepository.findByJobId(jobId)
            .orElseThrow(() -> new ResourceNotFoundException("Persisted analysis result not found for job: " + jobId));
        try {
            Map<String, Object> parsed = objectMapper.readValue(result.getResultJson(), new TypeReference<>() {});
            return Map.of(
                "jobId", jobId,
                "datasetId", result.getDatasetId(),
                "resultType", result.getResultType(),
                "validated", result.isValidated(),
                "createdAt", result.getCreatedAt(),
                "result", parsed
            );
        } catch (Exception ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "RESULT_DECODE_ERROR",
                "Failed decoding stored analysis payload.");
        }
    }

    public SseEmitter subscribeEvents(String jobId, GatewayPrincipal principal) {
        AnalysisJobEntity job = loadOwnedJob(jobId, principal);
        return eventPublisher.registerSse(jobId, jobStateService.toEvent(job));
    }

    private AnalysisJobEntity loadOwnedJob(String jobId, GatewayPrincipal principal) {
        AnalysisJobEntity job = jobRepository.findById(jobId)
            .orElseThrow(() -> new ResourceNotFoundException("Job not found: " + jobId));
        if (principal != null && !principal.isAdmin()
            && !"anonymous".equals(job.getOwnerUserId())
            && !job.getOwnerUserId().equals(principal.userId())) {
            throw new AccessDeniedException("User does not have access to job " + jobId);
        }
        return job;
    }

    private JobStatusResponse toResponse(AnalysisJobEntity job, boolean duplicateCoalesced) {
        List<JobStatusResponse.HistoryEntry> history = jobStateService.getHistory(job.getJobId()).stream()
            .map(h -> new JobStatusResponse.HistoryEntry(
                h.getFromState(), h.getToState(), h.getProgress(), h.getMessage(), h.getDurationMs(), h.getRecordedAt()))
            .toList();
        return new JobStatusResponse(
            job.getJobId(),
            job.getDatasetId(),
            job.getOwnerUserId(),
            job.getJobType(),
            job.getState(),
            job.getProgress(),
            job.getCurrentStage(),
            job.getPriority(),
            job.getAttemptCount(),
            job.getMaxAttempts(),
            duplicateCoalesced,
            job.getErrorMessage(),
            job.getCreatedAt(),
            job.getStartedAt(),
            job.getCompletedAt(),
            job.getUpdatedAt(),
            history
        );
    }
}
