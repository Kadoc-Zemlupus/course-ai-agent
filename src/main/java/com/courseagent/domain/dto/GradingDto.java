package com.courseagent.domain.dto;

import java.util.List;

public record GradingDto(
        String problemId,
        String questionType,
        boolean correct,
        int score,
        String referenceAnswer,
        List<String> matchedPoints,
        List<String> missingPoints,
        int answerTimes,
        Boolean previousCorrect
) {
}
