package com.courseagent.llm;

import java.util.function.Consumer;

public interface LlmGateway {

    /**
     * Synchronous chat completion call.
     */
    LlmResult chat(String systemPrompt, String userPrompt, double temperature, boolean jsonMode);

    /**
     * Streaming chat completion call invoking onDelta for each text chunk in real time.
     * Default implementation falls back to synchronous chat for simple mocks/tests.
     */
    default LlmResult streamChat(String systemPrompt, String userPrompt, double temperature, Consumer<String> onDelta) {
        LlmResult res = chat(systemPrompt, userPrompt, temperature, false);
        if (onDelta != null && res.content() != null && !res.content().isEmpty()) {
            onDelta.accept(res.content());
        }
        return res;
    }
}
