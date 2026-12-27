package com.analyticx.ai.infra;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import com.analyticx.ai.exception.CapacityExceededException;

@Service
@ConditionalOnProperty(name = "analyticx.infra.redis.enabled", havingValue = "false", matchIfMissing = true)
public class LocalStripedLockService implements CoordinationLockService {

    private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    @Override
    public <T> T withLock(String lockKey, Duration timeout, Supplier<T> action) {
        ReentrantLock lock = locks.computeIfAbsent(lockKey, k -> new ReentrantLock());
        boolean acquired = false;
        try {
            acquired = lock.tryLock(Math.max(100, timeout.toMillis()), TimeUnit.MILLISECONDS);
            if (!acquired) {
                throw new CapacityExceededException("Concurrent operation already holds lock for resource.");
            }
            return action.get();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new CapacityExceededException("Interrupted while waiting for coordination lock.");
        } finally {
            if (acquired) {
                lock.unlock();
            }
        }
    }
}
