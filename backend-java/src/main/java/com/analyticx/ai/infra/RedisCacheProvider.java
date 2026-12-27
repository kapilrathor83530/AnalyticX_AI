package com.analyticx.ai.infra;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "analyticx.infra.redis.enabled", havingValue = "true")
public class RedisCacheProvider implements CacheProvider {

    private static final Logger log = LoggerFactory.getLogger(RedisCacheProvider.class);

    private final StringRedisTemplate redisTemplate;
    private final ConcurrentHashMap<String, String> degradedFallback = new ConcurrentHashMap<>();
    private final AtomicLong hits = new AtomicLong(0);
    private final AtomicLong misses = new AtomicLong(0);

    public RedisCacheProvider(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public Optional<String> get(String key) {
        try {
            String value = redisTemplate.opsForValue().get(key);
            if (value == null) {
                misses.incrementAndGet();
                return Optional.ofNullable(degradedFallback.get(key));
            }
            hits.incrementAndGet();
            return Optional.of(value);
        } catch (Exception ex) {
            log.warn("Redis read degraded cleanly for key={}: {}", key, ex.getMessage());
            misses.incrementAndGet();
            return Optional.ofNullable(degradedFallback.get(key));
        }
    }

    @Override
    public void put(String key, String value, Duration ttl) {
        try {
            redisTemplate.opsForValue().set(key, value, ttl);
        } catch (Exception ex) {
            log.warn("Redis write degraded to local cache for key={}: {}", key, ex.getMessage());
            degradedFallback.put(key, value);
        }
    }

    @Override
    public void evict(String key) {
        degradedFallback.remove(key);
        try {
            redisTemplate.delete(key);
        } catch (Exception ex) {
            log.warn("Redis evict degraded cleanly for key={}: {}", key, ex.getMessage());
        }
    }

    @Override
    public void evictByPrefix(String prefix) {
        degradedFallback.keySet().removeIf(k -> k.startsWith(prefix));
        try {
            Set<String> keys = redisTemplate.keys(prefix + "*");
            if (keys != null && !keys.isEmpty()) {
                redisTemplate.delete(keys);
            }
        } catch (Exception ex) {
            log.warn("Redis prefix evict degraded cleanly: {}", ex.getMessage());
        }
    }

    @Override
    public long hitCount() { return hits.get(); }

    @Override
    public long missCount() { return misses.get(); }

    @Override
    public boolean isDistributedHealthy() {
        try {
            String pong = redisTemplate.getConnectionFactory().getConnection().ping();
            return "PONG".equalsIgnoreCase(pong);
        } catch (Exception ex) {
            return false;
        }
    }
}
