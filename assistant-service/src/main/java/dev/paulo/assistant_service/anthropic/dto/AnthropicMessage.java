package dev.paulo.assistant_service.anthropic.dto;

import java.util.List;

public record AnthropicMessage(String role, List<AnthropicContent> content) {}
