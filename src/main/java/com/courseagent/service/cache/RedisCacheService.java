package com.courseagent.service.cache;

import com.courseagent.config.AppProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Production Redis-backed CacheService:
 * - Hotspot Q&A cache with randomized TTL jitter (prevents cache avalanche)
 * - Multi-turn session memory stored in Redis List (RPUSH + LTRIM + EXPIRE)
 * - Fail-open on transient Redis outages so core Q&A remains available.
 */
@Service
@ConditionalOnProperty(name = "app.redis.enabled", havingValue = "true")
public class RedisCacheService implements CacheService {

    private static final Logger log = LoggerFactory.getLogger(RedisCacheService.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final int qaTtlSeconds;
    private final int sessionTtlSeconds;
    private final int maxTurns;

    public RedisCacheService(StringRedisTemplate redisTemplate,
                             ObjectMapper objectMapper,
                             AppProperties appProperties) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.qaTtlSeconds = Math.max(30, appProperties.getCache().getQaTtlSeconds());
        this.sessionTtlSeconds = Math.max(60, appProperties.getCache().getSessionTtlSeconds());
        this.maxTurns = Math.max(1, appProperties.getCache().getSessionMaxTurns());
    }

    @Override
    public Optional<CachedQaEntry> getQaCache(String courseCode, String normalizedQuery) {
        String key = LocalCacheService.buildQaKey(courseCode, normalizedQuery);
        try {
            String raw = redisTemplate.opsForValue().get(key);
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(raw, CachedQaEntry.class));
        } catch (Exception e) {
            log.warn("Redis getQaCache failed (fail-open): {}", rootCause(e));
            return Optional.empty();
        }
    }

    @Override
    public void putQaCache(String courseCode, String normalizedQuery, CachedQaEntry entry) {
        if (entry == null) return;
        String key = LocalCacheService.buildQaKey(courseCode, normalizedQuery);
        try {
            String json = objectMapper.writeValueAsString(entry);
            // Add 0~15% random TTL jitter to mitigate cache avalanche (缓存雪崩)
            int jitter = ThreadLocalRandom.current().nextInt(0, Math.max(10, qaTtlSeconds / 6));
            redisTemplate.opsForValue().set(key, json, Duration.ofSeconds(qaTtlSeconds + jitter));
        } catch (Exception e) {
            log.warn("Redis putQaCache failed (ignored): {}", rootCause(e));
        }
    }

    @Override
    public List<ConversationTurn> getSessionHistory(String sessionId) {
        String key = "session:hist:" + sessionId;
        try {
            List<String> rawList = redisTemplate.opsForList().range(key, 0, -1);
            if (rawList == null || rawList.isEmpty()) {
                return List.of();
            }
            List<ConversationTurn> turns = new ArrayList<>(rawList.size());
            for (String item : rawList) {
                turns.add(objectMapper.readValue(item, ConversationTurn.class));
            }
            return turns;
        } catch (Exception e) {
            log.warn("Redis getSessionHistory failed (fail-open): {}", rootCause(e));
            return List.of();
        }
    }

    @Override
    public void appendSessionTurn(String sessionId, String userMessage, String assistantReply) {
        String key = "session:hist:" + sessionId;
        try {
            String reply = (assistantReply != null && assistantReply.length() > 500)
                    ? assistantReply.substring(0, 500) + "..."
                    : (assistantReply == null ? "" : assistantReply);
            String json = objectMapper.writeValueAsString(new ConversationTurn(userMessage, reply));
            redisTemplate.opsForList().rightPush(key, json);
            redisTemplate.opsForList().trim(key, -maxTurns, -1);
            redisTemplate.expire(key, Duration.ofSeconds(sessionTtlSeconds));
        } catch (Exception e) {
            log.warn("Redis appendSessionTurn failed (ignored): {}", rootCause(e));
        }
    }

    @Override
    public void clearSessionHistory(String sessionId) {
        try {
            redisTemplate.delete("session:hist:" + sessionId);
        } catch (Exception e) {
            log.warn("Redis clearSessionHistory failed: {}", rootCause(e));
        }
    }

    private String rootCause(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null) {
            cur = cur.getCause();
        }
        return cur.getClass().getSimpleName() + ": " + cur.getMessage();
    }
}
