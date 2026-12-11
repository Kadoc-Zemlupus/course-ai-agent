package com.courseagent.llm;

public record LlmResult(
        String content,
        int promptTokens,
        int completionTokens
) {
}
