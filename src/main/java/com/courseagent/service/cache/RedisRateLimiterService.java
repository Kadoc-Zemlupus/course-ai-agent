package com.courseagent.service.cache;

import com.courseagent.config.AppProperties;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

/**
 * Production Redis Atomic Sliding-Window Rate Limiter using ZSET + Lua script.
 * Guarantees atomicity across concurrent instances (no check-then-act race condition).
 */
@Service
@ConditionalOnProperty(name = "app.redis.enabled", havingValue = "true")
public class RedisRateLimiterService implements RateLimiterService {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiterService.class);

    private static final String SLIDING_WINDOW_LUA = """
            local key = KEYS[1]
            local now = tonumber(ARGV[1])
            local windowMs = tonumber(ARGV[2])
            local maxReq = tonumber(ARGV[3])
            local member = ARGV[4]

            redis.call('ZREMRANGEBYSCORE', key, 0, now - windowMs)
            local current = redis.call('ZCARD', key)
            if current >= maxReq then
                return 0
            end
            redis.call('ZADD', key, now, member)
            redis.call('PEXPIRE', key, windowMs + 1000)
            return 1
            """;

    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<Long> script;
    private final long windowMs;
    private final int maxRequests;

    public RedisRateLimiterService(StringRedisTemplate redisTemplate, AppProperties appProperties) {
        this.redisTemplate = redisTemplate;
        this.windowMs = Math.max(1, appProperties.getRateLimit().getWindowSeconds()) * 1000L;
        this.maxRequests = Math.max(1, appProperties.getRateLimit().getMaxRequests());
        this.script = new DefaultRedisScript<>();
        this.script.setScriptText(SLIDING_WINDOW_LUA);
        this.script.setResultType(Long.class);
    }

    @Override
    public boolean tryAcquire(String sessionId) {
        String key = "ratelimit:sw:" + ((sessionId == null || sessionId.isBlank()) ? "default" : sessionId);
        try {
            Long allowed = redisTemplate.execute(
                    script,
                    List.of(key),
                    String.valueOf(System.currentTimeMillis()),
                    String.valueOf(windowMs),
                    String.valueOf(maxRequests),
                    UUID.randomUUID().toString()
            );
            return allowed != null && allowed == 1L;
        } catch (Exception e) {
            // Fail-open if Redis is temporarily unreachable
            Throwable root = e;
            while (root.getCause() != null) root = root.getCause();
            log.warn("Redis rate limit failed (fail-open): {}: {}", root.getClass().getSimpleName(), root.getMessage());
            return true;
        }
    }
}
