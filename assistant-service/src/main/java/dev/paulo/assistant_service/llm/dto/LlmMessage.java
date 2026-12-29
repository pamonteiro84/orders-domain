package dev.paulo.assistant_service.llm.dto;

import java.util.List;

public record LlmMessage(Role role, List<LlmContent> content) {

    public LlmMessage {
        content = List.copyOf(content);
    }

    public enum Role {
        USER,
        ASSISTANT
    }
}
