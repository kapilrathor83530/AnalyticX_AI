package com.analyticx.ai.infra;

import java.time.Duration;
import java.util.function.Supplier;

public interface CoordinationLockService {
    <T> T withLock(String lockKey, Duration timeout, Supplier<T> action);
}
