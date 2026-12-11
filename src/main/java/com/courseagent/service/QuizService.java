package com.courseagent.service;

import com.courseagent.domain.QuizProblem;
import com.courseagent.domain.dto.GradingDto;
import com.courseagent.domain.dto.ProblemDto;
import com.courseagent.llm.JsonRepairParser;
import com.courseagent.llm.LlmGateway;
import com.courseagent.llm.LlmResult;
import com.courseagent.llm.PromptTemplates;
import com.courseagent.mapper.QuizProblemMapper;
import com.courseagent.rag.RetrievedChunk;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dual-mode Quiz Generator (MCQ & SHORT_ANSWER) and Hybrid Grading Engine:
 * - MCQ: 100% deterministic Java answer comparison; LLM only produces supportive explanation.
 * - SHORT_ANSWER: Rubric-Based LLM-as-a-Judge (temperature=0.1) returning structured score & point breakdown.
 */
@Service
public class QuizService {

    private static final Logger log = LoggerFactory.getLogger(QuizService.class);
    private static final Pattern MCQ_OPTION_PATTERN = Pattern.compile("^[A-Da-d]$");

    private final QuizProblemMapper quizProblemMapper;
    private final LlmGateway llmGateway;
    private final JsonRepairParser jsonRepairParser;
    private final ObjectMapper objectMapper;

    public QuizService(QuizProblemMapper quizProblemMapper,
                       LlmGateway llmGateway,
                       JsonRepairParser jsonRepairParser,
                       ObjectMapper objectMapper) {
        this.quizProblemMapper = quizProblemMapper;
        this.llmGateway = llmGateway;
        this.jsonRepairParser = jsonRepairParser;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public QuizGenerationOutcome generateAndSave(String sessionId,
                                                 String courseCode,
                                                 String questionType,
                                                 String userRequest,
                                                 List<RetrievedChunk> contextChunks,
                                                 String traceId) {
        String normalizedType = "SHORT_ANSWER".equalsIgnoreCase(questionType) ? "SHORT_ANSWER" : "MCQ";
        String systemPrompt = "SHORT_ANSWER".equals(normalizedType)
                ? PromptTemplates.QUIZ_SHORT_ANSWER_SYSTEM
                : PromptTemplates.QUIZ_MCQ_SYSTEM;

        String userPrompt = "User request: " + userRequest + "\n\nCourse Slide Context:\n"
                + PromptTemplates.formatContext(contextChunks);

        JsonNode parsed = null;
        int totalPromptTokens = 0;
        int totalCompletionTokens = 0;
        Exception lastErr = null;

        for (int attempt = 1; attempt <= 2; attempt++) {
            LlmResult llmRes = llmGateway.chat(systemPrompt, userPrompt, 0.3, true);
            totalPromptTokens += llmRes.promptTokens();
            totalCompletionTokens += llmRes.completionTokens();
            try {
                JsonNode candidate = jsonRepairParser.parseObject(llmRes.content());
                validateQuizJson(candidate, normalizedType);
                parsed = candidate;
                break;
            } catch (Exception e) {
                lastErr = e;
                log.warn("[traceId={}] Quiz JSON parse attempt {} failed: {}", traceId, attempt, e.getMessage());
            }
        }

        if (parsed == null) {
            throw new BusinessException(500, "QUIZ_GENERATION_FAILED",
                    "Failed to generate a valid structured quiz question: "
                            + (lastErr != null ? lastErr.getMessage() : "unknown error"), traceId);
        }

        String problemId = UUID.randomUUID().toString();
        String topic = parsed.path("topic").asText("Course Topic");
        String questionText = parsed.path("questionText").asText().trim();
        String referenceAnswer = parsed.path("referenceAnswer").asText().trim();
        if ("MCQ".equals(normalizedType)) {
            referenceAnswer = referenceAnswer.substring(0, 1).toUpperCase();
        }
        String citation = parsed.path("citation").asText("");
        if (citation.isBlank() && !contextChunks.isEmpty()) {
            citation = contextChunks.get(0).citationLabel();
        }
        String rubricJson = null;
        if ("SHORT_ANSWER".equals(normalizedType) && parsed.has("rubric") && parsed.get("rubric").isArray()) {
            rubricJson = parsed.get("rubric").toString();
        }

        LocalDateTime now = LocalDateTime.now();
        QuizProblem entity = new QuizProblem();
        entity.setProblemId(problemId);
        entity.setSessionId(sessionId);
        entity.setCourseCode(courseCode);
        entity.setQuestionType(normalizedType);
        entity.setTopic(topic);
        entity.setQuestionText(questionText);
        entity.setReferenceAnswer(referenceAnswer);
        entity.setRubricJson(rubricJson);
        entity.setReferenceCitation(citation);
        entity.setAnswerTimes(0);
        entity.setLastCorrect(null);
        entity.setLastScore(null);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);

        quizProblemMapper.insert(entity);

        ProblemDto dto = new ProblemDto(problemId, normalizedType, topic, questionText, citation);
        return new QuizGenerationOutcome(dto, totalPromptTokens, totalCompletionTokens);
    }

    @Transactional
    public GradingOutcome gradeSubmission(String problemId, String userAnswer, String traceId) {
        QuizProblem problem = quizProblemMapper.findById(problemId);
        if (problem == null) {
            throw new BusinessException(400, "PROBLEM_NOT_FOUND",
                    "The problem_id you provided does not exist; please check it and try again.", traceId);
        }

        Boolean previousCorrect = problem.getLastCorrect();
        int priorAttempts = problem.getAnswerTimes() != null ? problem.getAnswerTimes() : 0;

        if ("SHORT_ANSWER".equalsIgnoreCase(problem.getQuestionType())) {
            return gradeShortAnswer(problem, userAnswer, priorAttempts, previousCorrect, traceId);
        }
        return gradeMcqDeterministically(problem, userAnswer, priorAttempts, previousCorrect, traceId);
    }

    private GradingOutcome gradeMcqDeterministically(QuizProblem problem,
                                                     String userAnswer,
                                                     int priorAttempts,
                                                     Boolean previousCorrect,
                                                     String traceId) {
        String trimmed = userAnswer == null ? "" : userAnswer.trim();
        if (!MCQ_OPTION_PATTERN.matcher(trimmed).matches()) {
            throw new BusinessException(400, "INVALID_MCQ_ANSWER",
                    "For single-choice questions, please submit a single option letter: A, B, C, or D.", traceId);
        }

        String submitted = trimmed.toUpperCase();
        String expected = problem.getReferenceAnswer().trim().toUpperCase();

        // Deterministic Java verdict (never delegated to LLM)
        boolean isCorrect = expected.equals(submitted);
        int score = isCorrect ? 100 : 0;

        quizProblemMapper.recordAttempt(problem.getProblemId(), isCorrect, score, LocalDateTime.now());
        int newAttemptCount = priorAttempts + 1;

        String tutorPrompt = """
                Question:
                %s

                Standard Correct Answer: %s
                Student Submitted Option: %s
                System Deterministic Verdict: %s
                Previous Attempts: %d (Previous Result: %s)
                Slide Citation: %s
                """.formatted(
                problem.getQuestionText(),
                expected,
                submitted,
                isCorrect ? "CORRECT" : "INCORRECT",
                priorAttempts,
                previousCorrect == null ? "None" : (previousCorrect ? "Correct" : "Incorrect"),
                problem.getReferenceCitation()
        );

        LlmResult llmRes = llmGateway.chat(PromptTemplates.MCQ_FEEDBACK_SYSTEM, tutorPrompt, 0.3, false);
        GradingDto grading = new GradingDto(
                problem.getProblemId(),
                "MCQ",
                isCorrect,
                score,
                expected,
                List.of(),
                List.of(),
                newAttemptCount,
                previousCorrect
        );
        return new GradingOutcome(grading, llmRes.content().trim(), llmRes.promptTokens(), llmRes.completionTokens());
    }

    private GradingOutcome gradeShortAnswer(QuizProblem problem,
                                            String userAnswer,
                                            int priorAttempts,
                                            Boolean previousCorrect,
                                            String traceId) {
        String rubricText = formatRubric(problem.getRubricJson());
        String judgePrompt = """
                Question:
                %s

                Reference Answer:
                %s

                Rubric Scoring Points:
                %s

                Student Submitted Answer:
                %s

                Previous Attempts: %d (Previous Result: %s)
                Slide Citation: %s
                """.formatted(
                problem.getQuestionText(),
                problem.getReferenceAnswer(),
                rubricText,
                userAnswer,
                priorAttempts,
                previousCorrect == null ? "None" : (previousCorrect ? "Pass" : "Needs Review"),
                problem.getReferenceCitation()
        );

        JsonNode judged = null;
        int totalPromptTokens = 0;
        int totalCompletionTokens = 0;

        for (int attempt = 1; attempt <= 2; attempt++) {
            LlmResult llmRes = llmGateway.chat(PromptTemplates.SHORT_ANSWER_JUDGE_SYSTEM, judgePrompt, 0.1, true);
            totalPromptTokens += llmRes.promptTokens();
            totalCompletionTokens += llmRes.completionTokens();
            try {
                JsonNode candidate = jsonRepairParser.parseObject(llmRes.content());
                if (candidate.has("score") && candidate.has("feedback")) {
                    judged = candidate;
                    break;
                }
            } catch (Exception e) {
                log.warn("[traceId={}] Short-answer judge JSON parse attempt {} failed: {}",
                        traceId, attempt, e.getMessage());
            }
        }

        if (judged == null) {
            throw new BusinessException(500, "GRADING_FAILED",
                    "Failed to parse structured grading result from LLM.", traceId);
        }

        int score = Math.max(0, Math.min(100, judged.path("score").asInt(0)));
        boolean isCorrect = score >= 60;
        List<String> matchedPoints = readStringList(judged.path("matchedPoints"));
        List<String> missingPoints = readStringList(judged.path("missingPoints"));
        String feedback = judged.path("feedback").asText("Grading completed.");

        quizProblemMapper.recordAttempt(problem.getProblemId(), isCorrect, score, LocalDateTime.now());
        int newAttemptCount = priorAttempts + 1;

        GradingDto grading = new GradingDto(
                problem.getProblemId(),
                "SHORT_ANSWER",
                isCorrect,
                score,
                problem.getReferenceAnswer(),
                matchedPoints,
                missingPoints,
                newAttemptCount,
                previousCorrect
        );
        return new GradingOutcome(grading, feedback, totalPromptTokens, totalCompletionTokens);
    }

    public List<QuizProblem> getWrongBook(String sessionId, String courseCode) {
        String safeSession = (sessionId == null || sessionId.isBlank()) ? "default-session" : sessionId.trim();
        return quizProblemMapper.findWrongBook(safeSession, courseCode);
    }

    private void validateQuizJson(JsonNode node, String questionType) {
        if (node.path("questionText").asText("").isBlank()) {
            throw new IllegalArgumentException("Missing questionText");
        }
        String ans = node.path("referenceAnswer").asText("").trim();
        if (ans.isBlank()) {
            throw new IllegalArgumentException("Missing referenceAnswer");
        }
        if ("MCQ".equals(questionType)) {
            String first = ans.substring(0, 1).toUpperCase();
            if (!MCQ_OPTION_PATTERN.matcher(first).matches()) {
                throw new IllegalArgumentException("Invalid MCQ referenceAnswer: " + ans);
            }
        }
    }

    private String formatRubric(String rubricJson) {
        if (rubricJson == null || rubricJson.isBlank()) {
            return "(Use reference answer key points)";
        }
        try {
            List<String> points = objectMapper.readValue(rubricJson, new TypeReference<>() {});
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < points.size(); i++) {
                sb.append(i + 1).append(". ").append(points.get(i)).append("\n");
            }
            return sb.toString();
        } catch (Exception e) {
            return rubricJson;
        }
    }

    private List<String> readStringList(JsonNode arrayNode) {
        List<String> out = new ArrayList<>();
        if (arrayNode != null && arrayNode.isArray()) {
            for (JsonNode n : arrayNode) {
                String text = n.asText("").trim();
                if (!text.isEmpty()) {
                    out.add(text);
                }
            }
        }
        return out;
    }

    public record QuizGenerationOutcome(ProblemDto problem, int promptTokens, int completionTokens) {}

    public record GradingOutcome(GradingDto grading, String feedback, int promptTokens, int completionTokens) {}
}
