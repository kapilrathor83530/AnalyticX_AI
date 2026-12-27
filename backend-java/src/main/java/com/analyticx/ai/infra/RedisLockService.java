package com.analyticx.ai.infra;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import com.analyticx.ai.exception.CapacityExceededException;

@Service
@ConditionalOnProperty(name = "analyticx.infra.redis.enabled", havingValue = "true")
public class RedisLockService implements CoordinationLockService {

    private static final Logger log = LoggerFactory.getLogger(RedisLockService.class);

    private final StringRedisTemplate redisTemplate;
    private final ConcurrentHashMap<String, ReentrantLock> fallbackLocks = new ConcurrentHashMap<>();

    public RedisLockService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public <T> T withLock(String lockKey, Duration timeout, Supplier<T> action) {
        String key = "analyticx:lock:" + lockKey;
        String token = UUID.randomUUID().toString();
        boolean acquiredRedis = false;
        try {
            Boolean ok = redisTemplate.opsForValue().setIfAbsent(key, token, Duration.ofSeconds(60));
            if (Boolean.FALSE.equals(ok)) {
                throw new CapacityExceededException("Concurrent operation already in progress for this dataset.");
            }
            acquiredRedis = true;
            return action.get();
        } catch (CapacityExceededException cee) {
            throw cee;
        } catch (Exception ex) {
            log.warn("Redis distributed lock degraded to local lock for {}: {}", lockKey, ex.getMessage());
            ReentrantLock local = fallbackLocks.computeIfAbsent(lockKey, k -> new ReentrantLock());
            local.lock();
            try {
                return action.get();
            } finally {
                local.unlock();
            }
        } finally {
            if (acquiredRedis) {
                try {
                    String current = redisTemplate.opsForValue().get(key);
                    if (token.equals(current)) {
                        redisTemplate.delete(key);
                    }
                } catch (Exception ignore) {
                    // Best-effort unlock; TTL guarantees safety.
                }
            }
        }
    }
}
