package com.courseagent.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.courseagent.config.AppProperties;
import com.courseagent.domain.KnowledgeChunk;
import com.courseagent.domain.QuizProblem;
import com.courseagent.domain.dto.ChatRequest;
import com.courseagent.domain.dto.ChatResponse;
import com.courseagent.llm.JsonRepairParser;
import com.courseagent.llm.LlmGateway;
import com.courseagent.llm.LlmResult;
import com.courseagent.mapper.ChatAuditLogMapper;
import com.courseagent.mapper.QuizProblemMapper;
import com.courseagent.rag.HybridRagService;
import com.courseagent.rag.RetrievedChunk;
import com.courseagent.service.cache.LocalCacheService;
import com.courseagent.service.cache.LocalRateLimiterService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AssistantOrchestratorTest {

    @Mock
    private LlmGateway llmGateway;
    @Mock
    private HybridRagService hybridRagService;
    @Mock
    private QuizProblemMapper quizProblemMapper;
    @Mock
    private ChatAuditLogMapper auditLogMapper;

    private LocalCacheService cacheService;
    private LocalRateLimiterService rateLimiterService;
    private AssistantOrchestratorService orchestrator;

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties();
        props.getRateLimit().setMaxRequests(5);
        props.getRateLimit().setWindowSeconds(60);
        props.getCache().setSessionMaxTurns(3);

        cacheService = new LocalCacheService(props);
        rateLimiterService = new LocalRateLimiterService(props);
        ObjectMapper om = new ObjectMapper();
        JsonRepairParser parser = new JsonRepairParser(om);
        QuizService quizService = new QuizService(quizProblemMapper, llmGateway, parser, om);
        orchestrator = new AssistantOrchestratorService(
                llmGateway, parser, hybridRagService, quizService, auditLogMapper,
                cacheService, rateLimiterService, Executors.newSingleThreadExecutor());
    }

    @Test
    void rejectsEmptyOrTooLongMessageWithoutCallingLlm() {
        BusinessException ex1 = assertThrows(BusinessException.class,
                () -> orchestrator.handleChat(new ChatRequest("s1", "SYE5006", "   ", "", "AUTO")));
        assertEquals(400, ex1.getHttpStatus());
        assertEquals("INVALID_LENGTH", ex1.getErrorCode());

        String overLimit = "a".repeat(1201);
        BusinessException ex2 = assertThrows(BusinessException.class,
                () -> orchestrator.handleChat(new ChatRequest("s1", "SYE5006", overLimit, "", "AUTO")));
        assertEquals(400, ex2.getHttpStatus());
        assertEquals("INVALID_LENGTH", ex2.getErrorCode());

        verifyNoInteractions(llmGateway);
    }

    @Test
    void fastPathMcqSubmission_gradesDeterministicallyAndSkipsClassifier() {
        QuizProblem stored = new QuizProblem();
        stored.setProblemId("prob-mcq-1");
        stored.setQuestionType("MCQ");
        stored.setQuestionText("Which model balances overstock vs understock?\nA. EOQ\nB. Newsvendor\nC. MRP\nD. CRP");
        stored.setReferenceAnswer("B");
        stored.setReferenceCitation("SYE_5006_Review.pdf · P16");
        stored.setAnswerTimes(0);

        when(quizProblemMapper.findById("prob-mcq-1")).thenReturn(stored);
        when(llmGateway.chat(anyString(), anyString(), anyDouble(), eq(false)))
                .thenReturn(new LlmResult("Well done! Newsvendor uses Critical Ratio.", 80, 20));

        ChatResponse res = orchestrator.handleChat(new ChatRequest("s1", "SYE5006", "b", "prob-mcq-1", "AUTO"));
        assertEquals("submit", res.route());
        assertNotNull(res.grading());
        assertTrue(res.grading().correct());
        assertEquals(100, res.grading().score());
        assertEquals("B", res.grading().referenceAnswer());
        assertEquals(1, res.grading().answerTimes());

        verify(llmGateway, times(1)).chat(anyString(), anyString(), anyDouble(), anyBoolean());
        verify(quizProblemMapper, times(1)).recordAttempt(eq("prob-mcq-1"), eq(true), eq(100), any());
    }

    @Test
    void fastPathShortAnswerSubmission_usesRubricJudgeAndParsesScoreBreakdown() {
        QuizProblem stored = new QuizProblem();
        stored.setProblemId("prob-sa-1");
        stored.setQuestionType("SHORT_ANSWER");
        stored.setQuestionText("Explain the Bullwhip Effect and one way to mitigate it.");
        stored.setReferenceAnswer("Upstream amplification of demand variability; mitigated by information sharing.");
        stored.setRubricJson("[\"Explain upstream demand amplification\",\"Provide a mitigation strategy\"]");
        stored.setReferenceCitation("SYE_5006_Review.pdf · P13");
        stored.setAnswerTimes(1);
        stored.setLastCorrect(false);

        when(quizProblemMapper.findById("prob-sa-1")).thenReturn(stored);
        when(llmGateway.chat(anyString(), anyString(), eq(0.1), eq(true)))
                .thenReturn(new LlmResult("""
                        ```json
                        {
                          "score": 85,
                          "matchedPoints": ["Explain upstream demand amplification", "Provide a mitigation strategy"],
                          "missingPoints": [],
                          "feedback": "Great improvement compared to your previous attempt!"
                        }
                        ```""", 120, 45));

        ChatResponse res = orchestrator.handleChat(new ChatRequest(
                "s1", "SYE5006", "Demand fluctuations amplify upstream; share POS data to reduce it.", "prob-sa-1", "AUTO"));

        assertEquals("submit", res.route());
        assertNotNull(res.grading());
        assertEquals("SHORT_ANSWER", res.grading().questionType());
        assertTrue(res.grading().correct());
        assertEquals(85, res.grading().score());
        assertEquals(2, res.grading().matchedPoints().size());
        assertEquals(2, res.grading().answerTimes());
        assertEquals(Boolean.FALSE, res.grading().previousCorrect());

        verify(llmGateway, times(1)).chat(anyString(), anyString(), eq(0.1), eq(true));
        verify(quizProblemMapper, times(1)).recordAttempt(eq("prob-sa-1"), eq(true), eq(85), any());
    }

    @Test
    void fastPathUnknownProblemId_returns400WithoutCallingLlm() {
        when(quizProblemMapper.findById("unknown-id")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> orchestrator.handleChat(new ChatRequest("s1", "SYE5006", "A", "unknown-id", "AUTO")));
        assertEquals(400, ex.getHttpStatus());
        assertEquals("PROBLEM_NOT_FOUND", ex.getErrorCode());
        verifyNoInteractions(llmGateway);
    }

    @Test
    void quizRoute_generatesShortAnswerAndHidesReferenceAnswerInDto() {
        KnowledgeChunk chunk = new KnowledgeChunk();
        chunk.setId(10L);
        chunk.setCourseCode("SYE5006");
        chunk.setFileName("SYE_5006_Review.pdf");
        chunk.setPageNo(13);
        chunk.setContent("Bullwhip Effect: Upstream amplification of small demand fluctuations.");

        when(hybridRagService.search(anyString(), eq("SYE5006"), eq(5)))
                .thenReturn(List.of(new RetrievedChunk(chunk, 0.03, 5.2, 0.7, 1, 1)));
        when(llmGateway.chat(anyString(), anyString(), eq(0.1), eq(true)))
                .thenReturn(new LlmResult("{\"route\":\"quiz\",\"quizType\":\"SHORT_ANSWER\",\"topic\":\"Bullwhip Effect\",\"reason\":\"asks short answer\"}", 50, 20));
        when(llmGateway.chat(anyString(), anyString(), eq(0.3), eq(true)))
                .thenReturn(new LlmResult("""
                        {
                          "topic": "Bullwhip Effect",
                          "questionText": "Define the Bullwhip Effect and list two mitigation measures.",
                          "referenceAnswer": "Upstream demand amplification; information sharing & continuous replenishment.",
                          "rubric": ["Definition of upstream amplification", "Two valid mitigations"],
                          "citation": "SYE_5006_Review.pdf · P13"
                        }""", 150, 60));

        ChatResponse res = orchestrator.handleChat(new ChatRequest(
                "s1", "SYE5006", "给我出一道牛鞭效应的简答题", "", "AUTO"));

        assertEquals("quiz", res.route());
        assertNotNull(res.problem());
        assertEquals("SHORT_ANSWER", res.problem().questionType());
        assertNotNull(res.problem().problemId());
        assertFalse(res.problem().questionText().contains("continuous replenishment"));
        verify(quizProblemMapper, times(1)).insert(any(QuizProblem.class));
    }

    @Test
    void unrelatedRoute_throws400WithPoliteReason() {
        when(llmGateway.chat(anyString(), anyString(), eq(0.1), eq(true)))
                .thenReturn(new LlmResult("{\"route\":\"unrelated\",\"quizType\":\"MCQ\",\"topic\":\"\",\"reason\":\"闲聊打招呼与课程无关\"}", 40, 15));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> orchestrator.handleChat(new ChatRequest("s1", "SYE5006", "你好，今天天气怎么样？", "", "AUTO")));
        assertEquals(400, ex.getHttpStatus());
        assertEquals("UNRELATED_INPUT", ex.getErrorCode());
        assertTrue(ex.getMessage().contains("无关"));
    }

    @Test
    void hotspotQaCache_hitsOnRepeatedQueryWithZeroExtraLlmCalls() {
        KnowledgeChunk chunk = new KnowledgeChunk();
        chunk.setId(20L);
        chunk.setCourseCode("SYE5006");
        chunk.setFileName("SYE_5006_Review.pdf");
        chunk.setPageNo(13);
        chunk.setContent("Bullwhip Effect: Upstream amplification of demand variability.");

        when(hybridRagService.search(anyString(), eq("SYE5006"), eq(5)))
                .thenReturn(List.of(new RetrievedChunk(chunk, 0.03, 5.2, 0.7, 1, 1)));
        when(llmGateway.chat(anyString(), anyString(), eq(0.1), eq(true)))
                .thenReturn(new LlmResult("{\"route\":\"answer\",\"quizType\":\"MCQ\",\"topic\":\"Bullwhip Effect\",\"reason\":\"\"}", 30, 15));
        when(llmGateway.chat(anyString(), anyString(), eq(0.0), eq(false)))
                .thenReturn(new LlmResult("Bullwhip Effect demand amplification", 20, 10));
        when(llmGateway.chat(anyString(), anyString(), eq(0.2), eq(false)))
                .thenReturn(new LlmResult("Bullwhip Effect is upstream demand amplification [SYE_5006_Review.pdf · P13].", 100, 30));

        ChatResponse first = orchestrator.handleChat(new ChatRequest(
                "s-cache", "SYE5006", "What is the Bullwhip Effect in supply chain?", "", "AUTO"));
        assertFalse(first.cacheHit());
        verify(llmGateway, times(3)).chat(anyString(), anyString(), anyDouble(), anyBoolean());

        // Repeated query with slight punctuation difference must hit cache with ZERO additional LLM calls!
        ChatResponse second = orchestrator.handleChat(new ChatRequest(
                "s-cache", "SYE5006", "what is the bullwhip effect in supply chain", "", "AUTO"));
        assertTrue(second.cacheHit());
        assertEquals(first.response(), second.response());
        verify(llmGateway, times(3)).chat(anyString(), anyString(), anyDouble(), anyBoolean());
    }

    @Test
    void slidingWindowRateLimiter_blocksSixthRequestWithHttp429() {
        for (int i = 0; i < 5; i++) {
            assertThrows(BusinessException.class,
                    () -> orchestrator.handleChat(new ChatRequest("s-rate", "SYE5006", "", "", "AUTO")));
        }
        BusinessException limited = assertThrows(BusinessException.class,
                () -> orchestrator.handleChat(new ChatRequest("s-rate", "SYE5006", "Valid question about EOQ", "", "AUTO")));
        assertEquals(429, limited.getHttpStatus());
        assertEquals("RATE_LIMIT_EXCEEDED", limited.getErrorCode());
    }

    @Test
    void sessionMemory_capsAtConfiguredMaxTurns() {
        cacheService.appendSessionTurn("s-mem", "Q1", "A1");
        cacheService.appendSessionTurn("s-mem", "Q2", "A2");
        cacheService.appendSessionTurn("s-mem", "Q3", "A3");
        cacheService.appendSessionTurn("s-mem", "Q4", "A4");

        var hist = cacheService.getSessionHistory("s-mem");
        assertEquals(3, hist.size());
        assertEquals("Q2", hist.get(0).userMessage());
        assertEquals("Q4", hist.get(2).userMessage());
    }
}
