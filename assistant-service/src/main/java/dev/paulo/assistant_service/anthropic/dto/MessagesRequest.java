package dev.paulo.assistant_service.anthropic.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public record MessagesRequest(
        String model,
        @JsonProperty("max_tokens") int maxTokens,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ToolDefinition> tools,
        List<Message> messages) {}
