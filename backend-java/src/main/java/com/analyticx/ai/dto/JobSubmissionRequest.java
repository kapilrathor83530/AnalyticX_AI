package com.analyticx.ai.dto;

import java.util.Map;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record JobSubmissionRequest(
    @NotNull(message = "datasetId is required")
    Long datasetId,

    @NotBlank(message = "jobType is required")
    String jobType,

    @Min(value = 1, message = "priority must be between 1 and 10")
    @Max(value = 10, message = "priority must be between 1 and 10")
    Integer priority,

    String idempotencyKey,

    Map<String, Object> options
) {
    public int resolvedPriority() {
        return priority == null ? 5 : priority;
    }
}
