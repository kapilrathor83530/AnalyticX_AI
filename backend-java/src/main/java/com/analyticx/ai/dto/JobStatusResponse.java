package com.analyticx.ai.dto;

import java.time.Instant;
import java.util.List;
import com.analyticx.ai.domain.JobState;

public record JobStatusResponse(
    String jobId,
    Long datasetId,
    String ownerUserId,
    String jobType,
    JobState state,
    int progress,
    String currentStage,
    int priority,
    int attemptCount,
    int maxAttempts,
    boolean duplicateCoalesced,
    String errorMessage,
    Instant createdAt,
    Instant startedAt,
    Instant completedAt,
    Instant updatedAt,
    List<HistoryEntry> history
) {
    public record HistoryEntry(
        String fromState,
        String toState,
        int progress,
        String message,
        long durationMs,
        Instant recordedAt
    ) {}
}
