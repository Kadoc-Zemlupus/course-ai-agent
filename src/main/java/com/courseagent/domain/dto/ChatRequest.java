package com.courseagent.domain.dto;

public record ChatRequest(
        String sessionId,
        String courseCode,
        String message,
        String problemId,
        String quizType
) {
    public String resolvedSessionId() {
        return (sessionId == null || sessionId.isBlank()) ? "default-session" : sessionId.trim();
    }

    public String resolvedCourseCode() {
        return (courseCode == null || courseCode.isBlank()) ? "ALL" : courseCode.trim().toUpperCase();
    }

    public String resolvedProblemId() {
        return (problemId == null) ? "" : problemId.trim();
    }

    public String resolvedQuizType() {
        return (quizType == null || quizType.isBlank()) ? "AUTO" : quizType.trim().toUpperCase();
    }
}
