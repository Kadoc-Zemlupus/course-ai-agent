package com.courseagent.service.cache;

import java.util.List;
import java.util.Optional;

/**
 * Dual-mode cache abstraction:
 * - prod (app.redis.enabled=true): backed by Redis (StringRedisTemplate with TTL)
 * - dev  (app.redis.enabled=false): backed by Caffeine in-memory cache with TTL
 */
public interface CacheService {

    Optional<CachedQaEntry> getQaCache(String courseCode, String normalizedQuery);

    void putQaCache(String courseCode, String normalizedQuery, CachedQaEntry entry);

    List<ConversationTurn> getSessionHistory(String sessionId);

    void appendSessionTurn(String sessionId, String userMessage, String assistantReply);

    void clearSessionHistory(String sessionId);
}
