package com.analyticx.ai.infra;

public interface JobDispatcher {
    void dispatch(String jobId, int priority);
    long currentQueueDepth();
}
