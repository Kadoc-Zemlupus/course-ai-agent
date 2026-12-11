package com.courseagent.service.cache;

import com.courseagent.config.AppProperties;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Local Caffeine-backed CacheService for zero-dependency dev & unit testing.
 */
@Service
@ConditionalOnProperty(name = "app.redis.enabled", havingValue = "false", matchIfMissing = true)
public class LocalCacheService implements CacheService {

    private final Cache<String, CachedQaEntry> qaCache;
    private final Cache<String, Deque<ConversationTurn>> sessionCache;
    private final int maxTurns;

    public LocalCacheService(AppProperties appProperties) {
        int qaTtl = Math.max(30, appProperties.getCache().getQaTtlSeconds());
        int sessionTtl = Math.max(60, appProperties.getCache().getSessionTtlSeconds());
        this.maxTurns = Math.max(1, appProperties.getCache().getSessionMaxTurns());

        this.qaCache = Caffeine.newBuilder()
                .expireAfterWrite(Duration.ofSeconds(qaTtl))
                .maximumSize(500)
                .build();

        this.sessionCache = Caffeine.newBuilder()
                .expireAfterAccess(Duration.ofSeconds(sessionTtl))
                .maximumSize(500)
                .build();
    }

    @Override
    public Optional<CachedQaEntry> getQaCache(String courseCode, String normalizedQuery) {
        return Optional.ofNullable(qaCache.getIfPresent(buildQaKey(courseCode, normalizedQuery)));
    }

    @Override
    public void putQaCache(String courseCode, String normalizedQuery, CachedQaEntry entry) {
        if (entry != null) {
            qaCache.put(buildQaKey(courseCode, normalizedQuery), entry);
        }
    }

    @Override
    public List<ConversationTurn> getSessionHistory(String sessionId) {
        Deque<ConversationTurn> deque = sessionCache.getIfPresent(sessionId);
        if (deque == null) {
            return List.of();
        }
        synchronized (deque) {
            return new ArrayList<>(deque);
        }
    }

    @Override
    public void appendSessionTurn(String sessionId, String userMessage, String assistantReply) {
        Deque<ConversationTurn> deque = sessionCache.get(sessionId, k -> new ArrayDeque<>());
        synchronized (deque) {
            deque.addLast(new ConversationTurn(userMessage, truncate(assistantReply, 500)));
            while (deque.size() > maxTurns) {
                deque.removeFirst();
            }
        }
    }

    @Override
    public void clearSessionHistory(String sessionId) {
        sessionCache.invalidate(sessionId);
    }

    static String buildQaKey(String courseCode, String normalizedQuery) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(normalizedQuery.getBytes(StandardCharsets.UTF_8));
            return "qa:" + courseCode + ":" + HexFormat.of().formatHex(hash).substring(0, 24);
        } catch (Exception e) {
            return "qa:" + courseCode + ":" + normalizedQuery.hashCode();
        }
    }

    private String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }
}
