package com.courseagent.service.cache;

public record ConversationTurn(
        String userMessage,
        String assistantReply
) {
}
