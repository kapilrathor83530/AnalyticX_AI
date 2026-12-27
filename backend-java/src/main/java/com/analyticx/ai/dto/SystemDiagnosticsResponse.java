package com.analyticx.ai.dto;

import java.time.Instant;
import java.util.Map;

public record SystemDiagnosticsResponse(
    Instant timestamp,
    String infraMode,
    boolean redisEnabled,
    boolean rabbitEnabled,
    boolean pythonServiceHealthy,
    boolean ollamaHealthy,
    long queuedOrActiveJobs,
    long queueDepth,
    int queueCapacity,
    int maxConcurrentJobs,
    int maxConcurrentOllamaCalls,
    long cacheHits,
    long cacheMisses,
    double cacheHitRate,
    long heapUsedMb,
    long heapMaxMb,
    int availableProcessors,
    double systemLoadAverage,
    Map<String, String> circuitBreakerStates
) {}
