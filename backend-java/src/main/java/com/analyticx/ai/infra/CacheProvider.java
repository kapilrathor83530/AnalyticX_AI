package com.analyticx.ai.infra;

import java.time.Duration;
import java.util.Optional;

public interface CacheProvider {
    Optional<String> get(String key);
    void put(String key, String value, Duration ttl);
    void evict(String key);
    void evictByPrefix(String prefix);
    long hitCount();
    long missCount();
    boolean isDistributedHealthy();
}
