package com.courseagent.service;

import com.courseagent.domain.ChatAuditLog;
import com.courseagent.domain.dto.ApiErrorResponse;
import com.courseagent.domain.dto.ChatRequest;
import com.courseagent.domain.dto.ChatResponse;
import com.courseagent.domain.dto.CitationDto;
import com.courseagent.llm.JsonRepairParser;
import com.courseagent.llm.LlmGateway;
import com.courseagent.llm.LlmResult;
import com.courseagent.llm.PromptTemplates;
import com.courseagent.mapper.ChatAuditLogMapper;
import com.courseagent.rag.HybridRagService;
import com.courseagent.rag.RetrievedChunk;
import com.courseagent.service.cache.CacheService;
import com.courseagent.service.cache.CachedQaEntry;
import com.courseagent.service.cache.ConversationTurn;
import com.courseagent.service.cache.RateLimiterService;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Central orchestrator implementing the SPEC 4-route state machine:
 * - Stage 1: Sliding-window rate limit (429) + length check (400) + Deterministic Fast-Path for problemId
 * - Stage 2: Hotspot Q&A Cache lookup (Redis in prod / Caffeine in dev)
 * - Stage 3: DeepSeek low-temp intent classifier -> answer (sync or SSE streaming) / quiz / submit / unrelated
 * - Memory & Audit: Multi-turn session history + chat_audit_log persistence.
 */
@Service
public class AssistantOrchestratorService {

    private static final Logger log = LoggerFactory.getLogger(AssistantOrchestratorService.class);

    private final LlmGateway llmGateway;
    private final JsonRepairParser jsonRepairParser;
    private final HybridRagService hybridRagService;
    private final QuizService quizService;
    private final ChatAuditLogMapper auditLogMapper;
    private final CacheService cacheService;
    private final RateLimiterService rateLimiterService;
    private final ExecutorService sseExecutor;

    public AssistantOrchestratorService(LlmGateway llmGateway,
                                        JsonRepairParser jsonRepairParser,
                                        HybridRagService hybridRagService,
                                        QuizService quizService,
                                        ChatAuditLogMapper auditLogMapper,
                                        CacheService cacheService,
                                        RateLimiterService rateLimiterService,
                                        @Qualifier("sseExecutor") ExecutorService sseExecutor) {
        this.llmGateway = llmGateway;
        this.jsonRepairParser = jsonRepairParser;
        this.hybridRagService = hybridRagService;
        this.quizService = quizService;
        this.auditLogMapper = auditLogMapper;
        this.cacheService = cacheService;
        this.rateLimiterService = rateLimiterService;
        this.sseExecutor = sseExecutor;
    }

    public ChatResponse handleChat(ChatRequest request) {
        long startMs = System.currentTimeMillis();
        String traceId = UUID.randomUUID().toString();
        String sessionId = request != null ? request.resolvedSessionId() : "default-session";
        String courseCode = request != null ? request.resolvedCourseCode() : "ALL";
        String rawMessage = (request != null && request.message() != null) ? request.message().trim() : "";
        String problemId = request != null ? request.resolvedProblemId() : "";
        String requestedQuizType = request != null ? request.resolvedQuizType() : "AUTO";

        // Stage 1a: Rate limit check (Redis Lua sliding window / local fallback)
        if (!rateLimiterService.tryAcquire(sessionId)) {
            recordAudit(traceId, sessionId, courseCode, "rate_limited", false, startMs, 0, 0, 429);
            throw new BusinessException(429, "RATE_LIMIT_EXCEEDED",
                    "Too many requests. Please slow down and try again in a few seconds.", traceId);
        }

        // Stage 1b: Pre-LLM input length validation (zero token cost)
        if (rawMessage.isEmpty() || rawMessage.length() > 1200) {
            recordAudit(traceId, sessionId, courseCode, "invalid_length", false, startMs, 0, 0, 400);
            throw new BusinessException(400, "INVALID_LENGTH",
                    "Message must contain 1 to 1200 characters.", traceId);
        }

        // Stage 1c: Deterministic Fast-Path — if problemId is provided, skip LLM intent classifier!
        if (!problemId.isEmpty()) {
            try {
                QuizService.GradingOutcome outcome = quizService.gradeSubmission(problemId, rawMessage, traceId);
                long latency = System.currentTimeMillis() - startMs;
                recordAudit(traceId, sessionId, courseCode, "fast_submit", false, startMs,
                        outcome.promptTokens(), outcome.completionTokens(), 200);
                return new ChatResponse(
                        traceId, "submit", false, latency, outcome.feedback(),
                        List.of(), null, outcome.grading()
                );
            } catch (BusinessException ex) {
                recordAudit(traceId, sessionId, courseCode, "fast_submit", false, startMs, 0, 0, ex.getHttpStatus());
                throw ex;
            }
        }

        // Stage 2: Hotspot Q&A cache check (skip if user explicitly requested quizType or query looks like quiz)
        String normalizedQuery = normalizeCacheQuery(rawMessage);
        if ("AUTO".equals(requestedQuizType) && !looksLikeFollowUp(rawMessage)) {
            Optional<CachedQaEntry> cached = cacheService.getQaCache(courseCode, normalizedQuery);
            if (cached.isPresent()) {
                long latency = System.currentTimeMillis() - startMs;
                recordAudit(traceId, sessionId, courseCode, "answer", true, startMs, 0, 0, 200);
                cacheService.appendSessionTurn(sessionId, rawMessage, cached.get().response());
                return new ChatResponse(
                        traceId, "answer", true, latency, cached.get().response(),
                        cached.get().citations(), null, null
                );
            }
        }

        // Stage 3: DeepSeek low-temperature intent classification (with JSON retry)
        ClassificationResult cls = classifyIntent(rawMessage, traceId);
        int promptTokens = cls.promptTokens();
        int completionTokens = cls.completionTokens();

        switch (cls.route()) {
            case "unrelated" -> {
                recordAudit(traceId, sessionId, courseCode, "unrelated", false, startMs,
                        promptTokens, completionTokens, 400);
                String reason = cls.reason().isBlank()
                        ? "This message is unrelated to SYE5006 or SYE6601 course materials."
                        : cls.reason();
                throw new BusinessException(400, "UNRELATED_INPUT", reason, traceId);
            }
            case "submit" -> {
                recordAudit(traceId, sessionId, courseCode, "submit_missing_id", false, startMs,
                        promptTokens, completionTokens, 400);
                throw new BusinessException(400, "MISSING_PROBLEM_ID",
                        "It looks like you are submitting an answer, but problemId is missing. Please include the problemId.", traceId);
            }
            case "quiz" -> {
                String effectiveQuizType = "AUTO".equals(requestedQuizType) ? cls.quizType() : requestedQuizType;
                String searchQuery = buildBilingualSearchQuery(rawMessage, cls.topic(), courseCode);
                List<RetrievedChunk> chunks = hybridRagService.search(searchQuery, courseCode, 5);
                if (chunks.isEmpty()) {
                    recordAudit(traceId, sessionId, courseCode, "quiz_empty_kb", false, startMs,
                            promptTokens, completionTokens, 400);
                    throw new BusinessException(400, "INSUFFICIENT_CONTEXT",
                            "No matching slides found for this topic. Make sure PDFs are ingested via /api/v1/kb/ingest.", traceId);
                }
                QuizService.QuizGenerationOutcome quizOut = quizService.generateAndSave(
                        sessionId, courseCode, effectiveQuizType, rawMessage, chunks, traceId);
                promptTokens += quizOut.promptTokens();
                completionTokens += quizOut.completionTokens();
                long latency = System.currentTimeMillis() - startMs;
                recordAudit(traceId, sessionId, courseCode, "quiz", false, startMs, promptTokens, completionTokens, 200);
                return new ChatResponse(
                        traceId, "quiz", false, latency, quizOut.problem().questionText(),
                        toCitations(chunks), quizOut.problem(), null
                );
            }
            default -> {
                // "answer" route: Bilingual Query Expansion -> Hybrid RAG -> Grounded Q&A with session memory
                List<ConversationTurn> history = cacheService.getSessionHistory(sessionId);
                ExpansionResult expanded = expandQueryForSlides(rawMessage, cls.topic(), history);
                promptTokens += expanded.promptTokens();
                completionTokens += expanded.completionTokens();

                List<RetrievedChunk> chunks = hybridRagService.search(expanded.expandedQuery(), courseCode, 5);
                String qaUserPrompt = buildGroundedQaPrompt(rawMessage, history, chunks);
                LlmResult answerRes = llmGateway.chat(PromptTemplates.GROUNDED_QA_SYSTEM, qaUserPrompt, 0.2, false);
                promptTokens += answerRes.promptTokens();
                completionTokens += answerRes.completionTokens();

                String reply = answerRes.content().trim();
                List<CitationDto> citations = toCitations(chunks);
                if (!looksLikeFollowUp(rawMessage) && !reply.isBlank()) {
                    cacheService.putQaCache(courseCode, normalizedQuery, new CachedQaEntry(reply, citations));
                }
                cacheService.appendSessionTurn(sessionId, rawMessage, reply);

                long latency = System.currentTimeMillis() - startMs;
                recordAudit(traceId, sessionId, courseCode, "answer", false, startMs, promptTokens, completionTokens, 200);
                return new ChatResponse(
                        traceId, "answer", false, latency, reply, citations, null, null
                );
            }
        }
    }

    /**
     * Real-time SSE Streaming Q&A endpoint. Emits:
     * - event: meta  { traceId, route, cacheHit, citations }
     * - event: delta { text }
     * - event: done  { latencyMs, ttftMs, cacheHit }
     * - event: error { traceId, errorCode, message }
     */
    public SseEmitter handleStreamChat(ChatRequest request) {
        SseEmitter emitter = new SseEmitter(60_000L);
        long startMs = System.currentTimeMillis();
        String traceId = UUID.randomUUID().toString();
        String sessionId = request != null ? request.resolvedSessionId() : "default-session";
        String courseCode = request != null ? request.resolvedCourseCode() : "ALL";
        String rawMessage = (request != null && request.message() != null) ? request.message().trim() : "";

        sseExecutor.execute(() -> {
            try {
                // Stage 1: Rate limit + length check
                if (!rateLimiterService.tryAcquire(sessionId)) {
                    recordAudit(traceId, sessionId, courseCode, "rate_limited", false, startMs, 0, 0, 429);
                    sendSseError(emitter, traceId, "RATE_LIMIT_EXCEEDED",
                            "Too many requests. Please slow down and try again in a few seconds.");
                    return;
                }
                if (rawMessage.isEmpty() || rawMessage.length() > 1200) {
                    recordAudit(traceId, sessionId, courseCode, "invalid_length", false, startMs, 0, 0, 400);
                    sendSseError(emitter, traceId, "INVALID_LENGTH",
                            "Message must contain 1 to 1200 characters.");
                    return;
                }

                // Stage 2: Cache hit fast-return over SSE
                String normalizedQuery = normalizeCacheQuery(rawMessage);
                if (!looksLikeFollowUp(rawMessage)) {
                    Optional<CachedQaEntry> cached = cacheService.getQaCache(courseCode, normalizedQuery);
                    if (cached.isPresent()) {
                        long ttft = System.currentTimeMillis() - startMs;
                        sendEvent(emitter, "meta", Map.of(
                                "traceId", traceId,
                                "route", "answer",
                                "cacheHit", true,
                                "citations", cached.get().citations()
                        ));
                        sendEvent(emitter, "delta", Map.of("text", cached.get().response()));
                        long totalMs = System.currentTimeMillis() - startMs;
                        sendEvent(emitter, "done", Map.of(
                                "latencyMs", totalMs,
                                "ttftMs", ttft,
                                "cacheHit", true
                        ));
                        cacheService.appendSessionTurn(sessionId, rawMessage, cached.get().response());
                        recordAudit(traceId, sessionId, courseCode, "answer_stream", true, startMs, 0, 0, 200);
                        emitter.complete();
                        return;
                    }
                }

                // Stage 3: Intent check
                ClassificationResult cls = classifyIntent(rawMessage, traceId);
                int promptTokens = cls.promptTokens();
                int completionTokens = cls.completionTokens();

                if ("unrelated".equals(cls.route())) {
                    recordAudit(traceId, sessionId, courseCode, "unrelated", false, startMs,
                            promptTokens, completionTokens, 400);
                    String reason = cls.reason().isBlank()
                            ? "This message is unrelated to SYE5006 or SYE6601 course materials."
                            : cls.reason();
                    sendSseError(emitter, traceId, "UNRELATED_INPUT", reason);
                    return;
                }

                // Grounded streaming answer
                List<ConversationTurn> history = cacheService.getSessionHistory(sessionId);
                ExpansionResult expanded = expandQueryForSlides(rawMessage, cls.topic(), history);
                promptTokens += expanded.promptTokens();
                completionTokens += expanded.completionTokens();

                List<RetrievedChunk> chunks = hybridRagService.search(expanded.expandedQuery(), courseCode, 5);
                List<CitationDto> citations = toCitations(chunks);

                // Push citations immediately before token generation completes!
                sendEvent(emitter, "meta", Map.of(
                        "traceId", traceId,
                        "route", "answer",
                        "cacheHit", false,
                        "citations", citations
                ));

                String qaUserPrompt = buildGroundedQaPrompt(rawMessage, history, chunks);
                AtomicLong firstTokenMs = new AtomicLong(-1);

                LlmResult streamRes = llmGateway.streamChat(
                        PromptTemplates.GROUNDED_QA_SYSTEM,
                        qaUserPrompt,
                        0.2,
                        delta -> {
                            firstTokenMs.compareAndSet(-1, System.currentTimeMillis() - startMs);
                            try {
                                sendEvent(emitter, "delta", Map.of("text", delta));
                            } catch (IOException ignored) {
                                // Client disconnected mid-stream
                            }
                        }
                );

                promptTokens += streamRes.promptTokens();
                completionTokens += streamRes.completionTokens();
                String reply = streamRes.content().trim();
                if (!looksLikeFollowUp(rawMessage) && !reply.isBlank()) {
                    cacheService.putQaCache(courseCode, normalizedQuery, new CachedQaEntry(reply, citations));
                }
                cacheService.appendSessionTurn(sessionId, rawMessage, reply);

                long totalMs = System.currentTimeMillis() - startMs;
                long ttft = firstTokenMs.get() >= 0 ? firstTokenMs.get() : totalMs;
                sendEvent(emitter, "done", Map.of(
                        "latencyMs", totalMs,
                        "ttftMs", ttft,
                        "cacheHit", false
                ));
                recordAudit(traceId, sessionId, courseCode, "answer_stream", false, startMs,
                        promptTokens, completionTokens, 200);
                emitter.complete();
            } catch (Exception e) {
                log.error("[traceId={}] SSE stream error: {}", traceId, e.getMessage());
                recordAudit(traceId, sessionId, courseCode, "answer_stream_err", false, startMs, 0, 0, 500);
                sendSseError(emitter, traceId, "STREAM_ERROR",
                        e.getMessage() != null ? e.getMessage() : "Streaming failed");
            }
        });

        return emitter;
    }

    public void clearSession(String sessionId) {
        cacheService.clearSessionHistory(sessionId);
    }

    private void sendEvent(SseEmitter emitter, String name, Object payload) throws IOException {
        emitter.send(SseEmitter.event().name(name).data(payload));
    }

    private void sendSseError(SseEmitter emitter, String traceId, String code, String msg) {
        try {
            sendEvent(emitter, "error", new ApiErrorResponse(traceId, code, msg));
            emitter.complete();
        } catch (IOException e) {
            emitter.completeWithError(e);
        }
    }

    private String buildGroundedQaPrompt(String rawMessage, List<ConversationTurn> history, List<RetrievedChunk> chunks) {
        StringBuilder sb = new StringBuilder();
        if (history != null && !history.isEmpty()) {
            sb.append("Recent Conversation History (for resolving follow-up references):\n");
            for (ConversationTurn t : history) {
                sb.append("User: ").append(t.userMessage()).append("\n")
                        .append("Assistant: ").append(t.assistantReply()).append("\n");
            }
            sb.append("\n");
        }
        sb.append("Current Student Question:\n").append(rawMessage).append("\n\n")
                .append("Course Slide Context:\n").append(PromptTemplates.formatContext(chunks));
        return sb.toString();
    }

    private ClassificationResult classifyIntent(String message, String traceId) {
        int promptTokens = 0;
        int completionTokens = 0;
        for (int attempt = 1; attempt <= 2; attempt++) {
            LlmResult res = llmGateway.chat(PromptTemplates.INTENT_CLASSIFIER_SYSTEM, message, 0.1, true);
            promptTokens += res.promptTokens();
            completionTokens += res.completionTokens();
            try {
                JsonNode node = jsonRepairParser.parseObject(res.content());
                String route = node.path("route").asText("answer").trim().toLowerCase(Locale.ROOT);
                if (!List.of("answer", "quiz", "submit", "unrelated").contains(route)) {
                    route = "answer";
                }
                String quizType = node.path("quizType").asText("MCQ").trim().toUpperCase(Locale.ROOT);
                if (!"SHORT_ANSWER".equals(quizType)) {
                    quizType = "MCQ";
                }
                String topic = node.path("topic").asText("").trim();
                String reason = node.path("reason").asText("").trim();
                return new ClassificationResult(route, quizType, topic, reason, promptTokens, completionTokens);
            } catch (Exception e) {
                log.warn("[traceId={}] Classifier JSON parse attempt {} failed: {}", traceId, attempt, e.getMessage());
            }
        }
        return new ClassificationResult("answer", "MCQ", message, "", promptTokens, completionTokens);
    }

    private ExpansionResult expandQueryForSlides(String originalMessage, String topicHint, List<ConversationTurn> history) {
        try {
            StringBuilder prompt = new StringBuilder();
            if (history != null && !history.isEmpty() && looksLikeFollowUp(originalMessage)) {
                ConversationTurn last = history.get(history.size() - 1);
                prompt.append("Previous user question: ").append(last.userMessage()).append("\n");
            }
            prompt.append("Question: ").append(originalMessage);
            if (!topicHint.isBlank()) {
                prompt.append("\nTopic hint: ").append(topicHint);
            }
            LlmResult res = llmGateway.chat(PromptTemplates.QUERY_EXPANSION_SYSTEM, prompt.toString(), 0.0, false);
            String expanded = (originalMessage + " " + topicHint + " " + res.content()).trim();
            return new ExpansionResult(expanded, res.promptTokens(), res.completionTokens());
        } catch (Exception e) {
            log.warn("Query expansion failed, falling back to raw query: {}", e.getMessage());
            return new ExpansionResult((originalMessage + " " + topicHint).trim(), 0, 0);
        }
    }

    private String buildBilingualSearchQuery(String rawMessage, String topicHint, String courseCode) {
        StringBuilder sb = new StringBuilder();
        if (topicHint != null && !topicHint.isBlank()) {
            sb.append(topicHint).append(' ');
        }
        sb.append(rawMessage);
        if (courseCode != null && !"ALL".equalsIgnoreCase(courseCode)) {
            sb.append(' ').append(courseCode);
        }
        return sb.toString().trim();
    }

    static String normalizeCacheQuery(String raw) {
        return raw.trim()
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ")
                .replaceAll("[？?!！。.,，]+$", "");
    }

    private boolean looksLikeFollowUp(String msg) {
        String lower = msg.toLowerCase(Locale.ROOT).trim();
        if (lower.length() <= 8) {
            return true;
        }
        if (lower.startsWith("它的") || lower.startsWith("它")) {
            return true;
        }
        if (lower.length() < 18 && lower.contains("它的")) {
            return true;
        }
        return lower.contains("再举") || lower.contains("详细说说")
                || lower.contains("上面") || lower.contains("刚才") || lower.contains("继续")
                || lower.contains("explain more") || lower.contains("give an example")
                || lower.contains("what about it");
    }

    private List<CitationDto> toCitations(List<RetrievedChunk> chunks) {
        return chunks.stream()
                .map(rc -> {
                    String content = rc.chunk().getContent();
                    String snippet = content.length() > 180 ? content.substring(0, 180) + "..." : content;
                    return new CitationDto(rc.chunk().getFileName(), rc.chunk().getPageNo(), snippet);
                })
                .toList();
    }

    private void recordAudit(String traceId, String sessionId, String courseCode, String routeType,
                             boolean cacheHit, long startMs, int promptTokens, int completionTokens, int statusCode) {
        try {
            ChatAuditLog audit = new ChatAuditLog();
            audit.setTraceId(traceId);
            audit.setSessionId(sessionId);
            audit.setCourseCode(courseCode);
            audit.setRouteType(routeType);
            audit.setCacheHit(cacheHit);
            audit.setLatencyMs((int) (System.currentTimeMillis() - startMs));
            audit.setPromptTokens(promptTokens);
            audit.setCompletionTokens(completionTokens);
            audit.setStatusCode(statusCode);
            audit.setCreatedAt(LocalDateTime.now());
            auditLogMapper.insert(audit);
        } catch (Exception e) {
            log.warn("[traceId={}] Failed to persist audit log: {}", traceId, e.getMessage());
        }
    }

    private record ClassificationResult(String route, String quizType, String topic, String reason,
                                        int promptTokens, int completionTokens) {}

    private record ExpansionResult(String expandedQuery, int promptTokens, int completionTokens) {}
}
