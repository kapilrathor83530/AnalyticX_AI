package com.analyticx.ai.domain;

public enum JobState {
    QUEUED,
    VALIDATING,
    PROFILING,
    CLEANING,
    ANALYZING,
    AI_PROCESSING,
    GENERATING_VISUALIZATIONS,
    COMPLETED,
    FAILED,
    CANCELLED;

    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }

    public boolean isInterruptedActiveState() {
        return this == VALIDATING || this == PROFILING || this == CLEANING
            || this == ANALYZING || this == AI_PROCESSING || this == GENERATING_VISUALIZATIONS;
    }
}
