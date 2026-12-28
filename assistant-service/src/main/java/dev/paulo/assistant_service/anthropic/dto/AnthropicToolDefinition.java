package dev.paulo.assistant_service.anthropic.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;

public record AnthropicToolDefinition(
        String name,
        String description,
        @JsonProperty("input_schema") Map<String, Object> inputSchema) {}
