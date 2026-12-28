package dev.paulo.assistant_service.anthropic.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record AnthropicUsage(
        @JsonProperty("input_tokens") int inputTokens,
        @JsonProperty("output_tokens") int outputTokens) {}
