package com.analyticx.ai.infra;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "analyticx.infra.redis.enabled", havingValue = "false", matchIfMissing = true)
public class LocalTtlCacheProvider implements CacheProvider {

    private static final int MAX_ENTRIES = 1000;

    private record Entry(String value, Instant expiresAt) {}

    private final ConcurrentHashMap<String, Entry> store = new ConcurrentHashMap<>();
    private final AtomicLong hits = new AtomicLong(0);
    private final AtomicLong misses = new AtomicLong(0);

    @Override
    public Optional<String> get(String key) {
        Entry entry = store.get(key);
        if (entry == null) {
            misses.incrementAndGet();
            return Optional.empty();
        }
        if (Instant.now().isAfter(entry.expiresAt())) {
            store.remove(key);
            misses.incrementAndGet();
            return Optional.empty();
        }
        hits.incrementAndGet();
        return Optional.of(entry.value());
    }

    @Override
    public void put(String key, String value, Duration ttl) {
        if (store.size() >= MAX_ENTRIES) {
            Instant now = Instant.now();
            store.entrySet().removeIf(e -> now.isAfter(e.getValue().expiresAt()));
            if (store.size() >= MAX_ENTRIES) {
                store.keySet().stream().limit(100).forEach(store::remove);
            }
        }
        store.put(key, new Entry(value, Instant.now().plus(ttl)));
    }

    @Override
    public void evict(String key) {
        store.remove(key);
    }

    @Override
    public void evictByPrefix(String prefix) {
        for (Map.Entry<String, Entry> e : store.entrySet()) {
            if (e.getKey().startsWith(prefix)) {
                store.remove(e.getKey());
            }
        }
    }

    @Override
    public long hitCount() { return hits.get(); }

    @Override
    public long missCount() { return misses.get(); }

    @Override
    public boolean isDistributedHealthy() { return true; }
}
