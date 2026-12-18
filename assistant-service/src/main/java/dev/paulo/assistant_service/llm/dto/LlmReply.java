package dev.paulo.assistant_service.llm.dto;

public record LlmReply(String text, boolean truncated, int inputTokens, int outputTokens) {}
