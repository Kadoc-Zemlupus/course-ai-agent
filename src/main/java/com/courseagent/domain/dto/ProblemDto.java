package com.courseagent.domain.dto;

public record ProblemDto(
        String problemId,
        String questionType,
        String topic,
        String questionText,
        String citation
) {
}
