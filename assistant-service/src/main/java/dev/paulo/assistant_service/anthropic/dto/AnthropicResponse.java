package dev.paulo.assistant_service.anthropic.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public record AnthropicResponse(
        List<AnthropicContent> content,
        @JsonProperty("stop_reason") String stopReason,
        AnthropicUsage usage) {}
