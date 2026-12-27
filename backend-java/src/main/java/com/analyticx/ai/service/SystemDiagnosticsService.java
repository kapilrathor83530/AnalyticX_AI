package com.analyticx.ai.service;

import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.analyticx.ai.client.PythonAnalyticsClient;
import com.analyticx.ai.config.AnalyticxProperties;
import com.analyticx.ai.domain.JobState;
import com.analyticx.ai.dto.SystemDiagnosticsResponse;
import com.analyticx.ai.infra.CacheProvider;
import com.analyticx.ai.infra.JobDispatcher;
import com.analyticx.ai.repository.AnalysisJobRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;

@Service
public class SystemDiagnosticsService {

    private static final Set<JobState> ACTIVE_STATES = Set.of(
        JobState.QUEUED, JobState.VALIDATING, JobState.PROFILING, JobState.CLEANING,
        JobState.ANALYZING, JobState.AI_PROCESSING, JobState.GENERATING_VISUALIZATIONS
    );

    private final AnalyticxProperties properties;
    private final AnalysisJobRepository jobRepository;
    private final JobDispatcher jobDispatcher;
    private final CacheProvider cacheProvider;
    private final PythonAnalyticsClient pythonClient;
    private final CircuitBreakerRegistry circuitBreakerRegistry;

    public SystemDiagnosticsService(
        AnalyticxProperties properties,
        AnalysisJobRepository jobRepository,
        JobDispatcher jobDispatcher,
        CacheProvider cacheProvider,
        PythonAnalyticsClient pythonClient,
        CircuitBreakerRegistry circuitBreakerRegistry
    ) {
        this.properties = properties;
        this.jobRepository = jobRepository;
        this.jobDispatcher = jobDispatcher;
        this.cacheProvider = cacheProvider;
        this.pythonClient = pythonClient;
        this.circuitBreakerRegistry = circuitBreakerRegistry;
    }

    public SystemDiagnosticsResponse collectDiagnostics(boolean probeUpstream) {
        boolean pyHealthy = false;
        boolean ollamaHealthy = false;
        if (probeUpstream) {
            try {
                Map<String, Object> health = pythonClient.probeInternalHealth();
                pyHealthy = health != null && !"unhealthy".equals(health.get("status"));
                if (health != null && health.get("ollama") instanceof Map<?, ?> ollamaMap) {
                    ollamaHealthy = Boolean.TRUE.equals(ollamaMap.get("available"));
                }
            } catch (Exception ignore) {
                pyHealthy = false;
            }
        }

        long hits = cacheProvider.hitCount();
        long misses = cacheProvider.missCount();
        double hitRate = (hits + misses) == 0 ? 0.0 : (double) hits / (hits + misses);

        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long maxMb = rt.maxMemory() / (1024 * 1024);
        double loadAvg = ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage();

        Map<String, String> cbStates = new LinkedHashMap<>();
        for (CircuitBreaker cb : circuitBreakerRegistry.getAllCircuitBreakers()) {
            cbStates.put(cb.getName(), cb.getState().name());
        }

        return new SystemDiagnosticsResponse(
            Instant.now(),
            properties.getInfra().getMode(),
            properties.getInfra().getRedis().isEnabled(),
            properties.getInfra().getRabbit().isEnabled(),
            pyHealthy,
            ollamaHealthy,
            jobRepository.countByStateIn(ACTIVE_STATES),
            jobDispatcher.currentQueueDepth(),
            properties.getConcurrency().getJobQueueCapacity(),
            properties.getConcurrency().getMaxConcurrentJobs(),
            properties.getConcurrency().getMaxConcurrentOllamaCalls(),
            hits,
            misses,
            Math.round(hitRate * 1000.0) / 1000.0,
            usedMb,
            maxMb,
            rt.availableProcessors(),
            loadAvg,
            cbStates
        );
    }
}
