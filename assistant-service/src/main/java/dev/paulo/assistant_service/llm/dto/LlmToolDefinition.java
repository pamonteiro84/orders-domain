package dev.paulo.assistant_service.llm.dto;

import java.util.Map;

public record LlmToolDefinition(String name, String description, Map<String, Object> inputSchema) {}
