package dev.paulo.assistant_service.llm.dto;

import java.util.Map;

public sealed interface LlmContent {

    record Text(String text) implements LlmContent {}

    record ToolCall(String id, String name, Map<String, Object> input) implements LlmContent {}

    record ToolResult(String toolCallId, String content, boolean isError) implements LlmContent {}
}
