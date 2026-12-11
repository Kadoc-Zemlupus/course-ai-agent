package com.courseagent.service.cache;

/**
 * Sliding-window rate limiter abstraction:
 * - prod (app.redis.enabled=true): Redis ZSET + Lua atomic script
 * - dev  (app.redis.enabled=false): thread-safe in-memory sliding window
 */
public interface RateLimiterService {

    boolean tryAcquire(String sessionId);
}
