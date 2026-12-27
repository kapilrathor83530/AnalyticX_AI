package com.analyticx.ai;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import com.analyticx.ai.config.AnalyticxProperties;
import com.analyticx.ai.exception.CapacityExceededException;
import com.analyticx.ai.infra.LocalPriorityJobDispatcher;
import com.analyticx.ai.infra.LocalTtlCacheProvider;
import com.analyticx.ai.infra.RateLimiterService;
import com.analyticx.ai.infra.RedisCacheProvider;

import static org.junit.jupiter.api.Assertions.*;

class InfraResilienceUnitTest {

    @Test
    void redisCacheDegradesGracefullyWhenRedisIsDown() {
        StringRedisTemplate template = Mockito.mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = Mockito.mock(ValueOperations.class);
        RedisConnectionFactory factory = Mockito.mock(RedisConnectionFactory.class);
        RedisConnection conn = Mockito.mock(RedisConnection.class);

        Mockito.when(template.opsForValue()).thenReturn(ops);
        Mockito.doThrow(new RuntimeException("Redis connection refused")).when(ops)
            .set(Mockito.anyString(), Mockito.anyString(), Mockito.any(Duration.class));
        Mockito.when(ops.get(Mockito.anyString())).thenThrow(new RuntimeException("Redis connection refused"));
        Mockito.when(template.getConnectionFactory()).thenReturn(factory);
        Mockito.when(factory.getConnection()).thenReturn(conn);
        Mockito.when(conn.ping()).thenThrow(new RuntimeException("Redis unreachable"));

        RedisCacheProvider cache = new RedisCacheProvider(template);
        assertFalse(cache.isDistributedHealthy());

        assertDoesNotThrow(() -> cache.put("k1", "v1", Duration.ofMinutes(5)));
        assertEquals("v1", cache.get("k1").orElse(null));
        assertDoesNotThrow(() -> cache.evict("k1"));
        assertTrue(cache.get("k1").isEmpty());
    }

    @Test
    void localQueueEnforcesBackpressureWhenOverloaded() {
        AnalyticxProperties props = new AnalyticxProperties();
        props.getConcurrency().setMaxConcurrentJobs(1);
        props.getConcurrency().setJobQueueCapacity(2);

        LocalPriorityJobDispatcher dispatcher = new LocalPriorityJobDispatcher(props, jobId -> {});
        // Note: intentionally not starting worker threads so items stay queued deterministically
        dispatcher.dispatch("job_1", 5);
        dispatcher.dispatch("job_2", 9);
        assertEquals(2L, dispatcher.currentQueueDepth());

        assertThrows(CapacityExceededException.class, () -> dispatcher.dispatch("job_3", 5));
    }

    @Test
    void rateLimiterEnforcesPerUserQuota() {
        AnalyticxProperties props = new AnalyticxProperties();
        props.getConcurrency().setPerUserRequestsPerMinute(10);
        RateLimiterService limiter = new RateLimiterService(props);

        for (int i = 0; i < 10; i++) {
            assertTrue(limiter.tryAcquire("user:u1"), "Request " + i + " should pass");
        }
        assertFalse(limiter.tryAcquire("user:u1"), "11th request must be rate-limited");
        assertTrue(limiter.tryAcquire("user:u2"), "Other user stays isolated");
    }

    @Test
    void localTtlCacheTracksHitsMissesAndPrefixEviction() {
        LocalTtlCacheProvider cache = new LocalTtlCacheProvider();
        assertTrue(cache.get("missing").isEmpty());
        cache.put("ds:42:eda", "{\"ok\":true}", Duration.ofMinutes(10));
        cache.put("ds:43:eda", "{\"ok\":true}", Duration.ofMinutes(10));

        assertTrue(cache.get("ds:42:eda").isPresent());
        assertEquals(1L, cache.hitCount());
        assertEquals(1L, cache.missCount());

        cache.evictByPrefix("ds:42:");
        assertTrue(cache.get("ds:42:eda").isEmpty());
        assertTrue(cache.get("ds:43:eda").isPresent());
    }
}
