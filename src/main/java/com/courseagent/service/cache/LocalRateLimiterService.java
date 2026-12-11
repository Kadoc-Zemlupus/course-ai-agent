package com.courseagent.service.cache;

import com.courseagent.config.AppProperties;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Thread-safe local sliding-window rate limiter (mirrors the Redis ZSET Lua behavior in dev mode).
 */
@Service
@ConditionalOnProperty(name = "app.redis.enabled", havingValue = "false", matchIfMissing = true)
public class LocalRateLimiterService implements RateLimiterService {

    private final long windowMs;
    private final int maxRequests;
    private final ConcurrentHashMap<String, Deque<Long>> windows = new ConcurrentHashMap<>();

    public LocalRateLimiterService(AppProperties appProperties) {
        this.windowMs = Math.max(1, appProperties.getRateLimit().getWindowSeconds()) * 1000L;
        this.maxRequests = Math.max(1, appProperties.getRateLimit().getMaxRequests());
    }

    @Override
    public boolean tryAcquire(String sessionId) {
        String key = (sessionId == null || sessionId.isBlank()) ? "default" : sessionId;
        long now = System.currentTimeMillis();
        long cutoff = now - windowMs;
        Deque<Long> timestamps = windows.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoff) {
                timestamps.removeFirst();
            }
            if (timestamps.size() >= maxRequests) {
                return false;
            }
            timestamps.addLast(now);
            return true;
        }
    }
}
