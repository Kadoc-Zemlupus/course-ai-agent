package com.courseagent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private String coursePptDir = "D:/projects/course-ai-agent/course-ppt";
    private RedisProps redis = new RedisProps();
    private RateLimitProps rateLimit = new RateLimitProps();
    private CacheProps cache = new CacheProps();
    private RagProps rag = new RagProps();
    private LlmProps llm = new LlmProps();
    private EmbeddingProps embedding = new EmbeddingProps();

    public String getCoursePptDir() { return coursePptDir; }
    public void setCoursePptDir(String coursePptDir) { this.coursePptDir = coursePptDir; }
    public RedisProps getRedis() { return redis; }
    public void setRedis(RedisProps redis) { this.redis = redis; }
    public RateLimitProps getRateLimit() { return rateLimit; }
    public void setRateLimit(RateLimitProps rateLimit) { this.rateLimit = rateLimit; }
    public CacheProps getCache() { return cache; }
    public void setCache(CacheProps cache) { this.cache = cache; }
    public RagProps getRag() { return rag; }
    public void setRag(RagProps rag) { this.rag = rag; }
    public LlmProps getLlm() { return llm; }
    public void setLlm(LlmProps llm) { this.llm = llm; }
    public EmbeddingProps getEmbedding() { return embedding; }
    public void setEmbedding(EmbeddingProps embedding) { this.embedding = embedding; }

    public static class RedisProps {
        private boolean enabled = false;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }

    public static class RateLimitProps {
        private int windowSeconds = 60;
        private int maxRequests = 20;
        public int getWindowSeconds() { return windowSeconds; }
        public void setWindowSeconds(int windowSeconds) { this.windowSeconds = windowSeconds; }
        public int getMaxRequests() { return maxRequests; }
        public void setMaxRequests(int maxRequests) { this.maxRequests = maxRequests; }
    }

    public static class CacheProps {
        private int qaTtlSeconds = 1800;
        private int sessionTtlSeconds = 3600;
        private int sessionMaxTurns = 6;
        public int getQaTtlSeconds() { return qaTtlSeconds; }
        public void setQaTtlSeconds(int qaTtlSeconds) { this.qaTtlSeconds = qaTtlSeconds; }
        public int getSessionTtlSeconds() { return sessionTtlSeconds; }
        public void setSessionTtlSeconds(int sessionTtlSeconds) { this.sessionTtlSeconds = sessionTtlSeconds; }
        public int getSessionMaxTurns() { return sessionMaxTurns; }
        public void setSessionMaxTurns(int sessionMaxTurns) { this.sessionMaxTurns = sessionMaxTurns; }
    }

    public static class RagProps {
        private int chunkSize = 500;
        private int chunkOverlap = 80;
        private int topK = 5;
        private int rrfK = 60;
        public int getChunkSize() { return chunkSize; }
        public void setChunkSize(int chunkSize) { this.chunkSize = chunkSize; }
        public int getChunkOverlap() { return chunkOverlap; }
        public void setChunkOverlap(int chunkOverlap) { this.chunkOverlap = chunkOverlap; }
        public int getTopK() { return topK; }
        public void setTopK(int topK) { this.topK = topK; }
        public int getRrfK() { return rrfK; }
        public void setRrfK(int rrfK) { this.rrfK = rrfK; }
    }

    public static class LlmProps {
        private String baseUrl = "https://api.deepseek.com";
        private String apiKey = "";
        private String apiKeyFile = "";
        private String model = "deepseek-chat";
        private int timeoutSeconds = 45;
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }
        public String getApiKeyFile() { return apiKeyFile; }
        public void setApiKeyFile(String apiKeyFile) { this.apiKeyFile = apiKeyFile; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public int getTimeoutSeconds() { return timeoutSeconds; }
        public void setTimeoutSeconds(int timeoutSeconds) { this.timeoutSeconds = timeoutSeconds; }
    }

    public static class EmbeddingProps {
        private boolean enabled = false;
        private String baseUrl = "";
        private String apiKey = "";
        private String model = "";
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
    }
}
