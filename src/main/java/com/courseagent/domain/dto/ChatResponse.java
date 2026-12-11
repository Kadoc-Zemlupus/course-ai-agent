package com.courseagent.domain.dto;

import java.util.List;

public record ChatResponse(
        String traceId,
        String route,
        boolean cacheHit,
        long latencyMs,
        String response,
        List<CitationDto> citations,
        ProblemDto problem,
        GradingDto grading
) {
}
