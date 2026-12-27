package com.analyticx.ai.service;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

import com.analyticx.ai.client.PythonAnalyticsClient;
import com.analyticx.ai.domain.AnalysisJobEntity;
import com.analyticx.ai.domain.DatasetRegistryEntity;
import com.analyticx.ai.domain.JobState;
import com.analyticx.ai.exception.StorageValidationException;
import com.analyticx.ai.infra.CacheProvider;
import com.analyticx.ai.infra.JobExecutionHandler;
import com.analyticx.ai.repository.AnalysisJobRepository;
import com.analyticx.ai.repository.DatasetRegistryRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

@Service
public class JobExecutionWorker implements JobExecutionHandler {

    private static final Logger log = LoggerFactory.getLogger(JobExecutionWorker.class);

    private final AnalysisJobRepository jobRepository;
    private final DatasetRegistryRepository datasetRegistryRepository;
    private final JobStateService jobStateService;
    private final PythonAnalyticsClient pythonClient;
    private final CacheProvider cacheProvider;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    public JobExecutionWorker(
        AnalysisJobRepository jobRepository,
        DatasetRegistryRepository datasetRegistryRepository,
        JobStateService jobStateService,
        PythonAnalyticsClient pythonClient,
        CacheProvider cacheProvider,
        AuditService auditService,
        ObjectMapper objectMapper,
        MeterRegistry meterRegistry
    ) {
        this.jobRepository = jobRepository;
        this.datasetRegistryRepository = datasetRegistryRepository;
        this.jobStateService = jobStateService;
        this.pythonClient = pythonClient;
        this.cacheProvider = cacheProvider;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
    }

    @Override
    public void processJob(String jobId) {
        AnalysisJobEntity job = jobRepository.findById(jobId).orElse(null);
        if (job == null || job.getState() == JobState.CANCELLED || job.getState() == JobState.COMPLETED) {
            return;
        }

        Timer.Sample sample = Timer.start(meterRegistry);
        long startMs = System.currentTimeMillis();
        int attempt = jobStateService.incrementAttempt(jobId);
        int maxAttempts = Math.max(1, job.getMaxAttempts());

        try {
            Map<String, Object> result = executeWithRetryLoop(jobId, job, attempt, maxAttempts);
            if (isCancelled(jobId)) {
                return;
            }
            if (result == null || result.isEmpty()) {
                throw new IllegalStateException("Analytics result validation failed: empty payload returned.");
            }

            String resultJson = objectMapper.writeValueAsString(result);
            String fingerprint = resolveSchemaFingerprint(job.getDatasetId());
            long elapsed = System.currentTimeMillis() - startMs;

            jobStateService.saveValidatedResultAndComplete(
                jobId,
                job.getDatasetId(),
                fingerprint,
                job.getJobType(),
                resultJson,
                elapsed
            );

            cacheProvider.put("ds:" + job.getDatasetId() + ":result:" + job.getJobType(),
                resultJson, Duration.ofMinutes(20));

            meterRegistry.counter("analyticx.jobs.completed", "type", job.getJobType()).increment();
            auditService.record(job.getOwnerUserId(), "JOB_COMPLETED", "JOB", jobId, 200,
                "datasetId=" + job.getDatasetId() + ", elapsedMs=" + elapsed);
        } catch (Exception ex) {
            if (!isCancelled(jobId)) {
                long elapsed = System.currentTimeMillis() - startMs;
                String msg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                jobStateService.transition(jobId, JobState.FAILED, 0, "Job execution failed: " + msg, msg, elapsed);
                meterRegistry.counter("analyticx.jobs.failed", "type", job.getJobType()).increment();
                auditService.record(job.getOwnerUserId(), "JOB_FAILED", "JOB", jobId, 500, msg);
            }
        } finally {
            sample.stop(meterRegistry.timer("analyticx.jobs.duration", "type", job.getJobType()));
        }
    }

    private Map<String, Object> executeWithRetryLoop(String jobId, AnalysisJobEntity job, int initialAttempt, int maxAttempts) {
        int currentAttempt = initialAttempt;
        while (true) {
            try {
                return executeStages(jobId, job);
            } catch (HttpClientErrorException | StorageValidationException permanent) {
                log.warn("Permanent error on jobId={}: {}", jobId, permanent.getMessage());
                throw permanent;
            } catch (Exception transientEx) {
                if (currentAttempt >= maxAttempts || isCancelled(jobId)) {
                    throw new RuntimeException(transientEx.getMessage(), transientEx);
                }
                long baseMs = 400L * (1L << Math.min(4, currentAttempt - 1));
                long jitterMs = ThreadLocalRandom.current().nextLong(50, 200);
                log.warn("Transient failure on jobId={} (attempt {}/{}), backing off {}ms: {}",
                    jobId, currentAttempt, maxAttempts, baseMs + jitterMs, transientEx.getMessage());
                try {
                    Thread.sleep(baseMs + jitterMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException("Interrupted during retry backoff", ie);
                }
                currentAttempt = jobStateService.incrementAttempt(jobId);
            }
        }
    }

    private Map<String, Object> executeStages(String jobId, AnalysisJobEntity job) throws Exception {
        long dsId = job.getDatasetId();
        String type = job.getJobType().toUpperCase();
        Map<String, Object> options = parseOptions(job.getRequestPayload());
        boolean refresh = Boolean.TRUE.equals(options.get("refresh"));

        checkCancelled(jobId);
        jobStateService.transition(jobId, JobState.VALIDATING, 12, "Validating dataset schema and permissions", null, 0L);

        checkCancelled(jobId);
        jobStateService.transition(jobId, JobState.PROFILING, 28, "Profiling columns and data types", null, 0L);
        Map<String, Object> understanding = pythonClient.getUnderstanding(dsId);

        if ("AUTO_CLEAN".equals(type) || Boolean.TRUE.equals(options.get("autoClean"))) {
            checkCancelled(jobId);
            jobStateService.transition(jobId, JobState.CLEANING, 46, "Applying automated data cleaning", null, 0L);
            boolean saveVersion = Boolean.TRUE.equals(options.get("saveAsNewVersion"));
            Map<String, Object> cleaned = pythonClient.autoClean(dsId, saveVersion);
            if ("AUTO_CLEAN".equals(type)) {
                return Map.of("understanding", understanding, "cleaning", cleaned, "job_type", type);
            }
        }

        checkCancelled(jobId);
        jobStateService.transition(jobId, JobState.ANALYZING, 65, "Computing statistical EDA and correlations", null, 0L);
        Map<String, Object> eda = pythonClient.getEda(dsId);
        Map<String, Object> edaReport = pythonClient.getEdaReport(dsId);

        Map<String, Object> combined = new LinkedHashMap<>();
        combined.put("dataset_id", dsId);
        combined.put("job_type", type);
        combined.put("understanding", understanding);
        combined.put("eda", eda);
        combined.put("eda_report", edaReport);

        if ("PROJECT_INSIGHTS".equals(type) || "FULL_PIPELINE".equals(type)) {
            checkCancelled(jobId);
            jobStateService.transition(jobId, JobState.AI_PROCESSING, 82, "Running bounded AI insight synthesis", null, 0L);
            Map<String, Object> insights = pythonClient.getOrRefreshProjectInsights(dsId, refresh);

            checkCancelled(jobId);
            jobStateService.transition(jobId, JobState.GENERATING_VISUALIZATIONS, 93, "Validating chart specifications", null, 0L);
            if (insights != null) {
                combined.putAll(insights);
            }
        }
        return combined;
    }

    private void checkCancelled(String jobId) {
        if (isCancelled(jobId)) {
            throw new IllegalStateException("Job cancelled by user");
        }
    }

    private boolean isCancelled(String jobId) {
        return jobRepository.findById(jobId)
            .map(j -> j.getState() == JobState.CANCELLED)
            .orElse(true);
    }

    private String resolveSchemaFingerprint(Long datasetId) {
        return datasetRegistryRepository.findByPythonDatasetId(datasetId)
            .map(DatasetRegistryEntity::getSchemaFingerprint)
            .orElse("");
    }

    private Map<String, Object> parseOptions(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return Map.of();
        }
    }
}
