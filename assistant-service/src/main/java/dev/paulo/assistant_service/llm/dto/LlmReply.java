package dev.paulo.assistant_service.llm.dto;

import java.util.List;

public record LlmReply(List<LlmContent> content, StopReason stopReason, int inputTokens, int outputTokens) {

    public enum StopReason {
        END_TURN,
        TOOL_USE,
        MAX_TOKENS,
        OTHER
    }

    public LlmReply {
        content = List.copyOf(content);
    }

    public List<LlmContent.ToolCall> toolCalls() {
        return content.stream()
                .filter(LlmContent.ToolCall.class::isInstance)
                .map(LlmContent.ToolCall.class::cast)
                .toList();
    }
}
