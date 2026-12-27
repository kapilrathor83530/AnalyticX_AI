package com.analyticx.ai.infra;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.stereotype.Service;
import com.analyticx.ai.config.AnalyticxProperties;

@Service
public class RateLimiterService {

    private static final class WindowBucket {
        volatile long windowEpochMinute;
        final AtomicInteger count = new AtomicInteger(0);

        WindowBucket(long epochMinute) {
            this.windowEpochMinute = epochMinute;
        }
    }

    private final ConcurrentHashMap<String, WindowBucket> buckets = new ConcurrentHashMap<>();
    private final AnalyticxProperties properties;

    public RateLimiterService(AnalyticxProperties properties) {
        this.properties = properties;
    }

    public boolean tryAcquire(String key) {
        int limit = Math.max(10, properties.getConcurrency().getPerUserRequestsPerMinute());
        long currentMinute = System.currentTimeMillis() / Duration.ofMinutes(1).toMillis();
        WindowBucket bucket = buckets.computeIfAbsent(key, k -> new WindowBucket(currentMinute));
        synchronized (bucket) {
            if (bucket.windowEpochMinute != currentMinute) {
                bucket.windowEpochMinute = currentMinute;
                bucket.count.set(0);
            }
            return bucket.count.incrementAndGet() <= limit;
        }
    }
}
