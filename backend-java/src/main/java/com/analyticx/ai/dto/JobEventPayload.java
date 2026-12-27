package com.analyticx.ai.dto;

import java.time.Instant;
import com.analyticx.ai.domain.JobState;

public record JobEventPayload(
    String jobId,
    Long datasetId,
    String jobType,
    JobState state,
    int progress,
    String currentStage,
    String errorMessage,
    Instant timestamp
) {}
