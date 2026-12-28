package dev.paulo.assistant_service.assistant.tool;

import dev.paulo.assistant_service.llm.dto.LlmToolDefinition;
import java.util.Map;

public interface Tool {

    LlmToolDefinition definition();

    String execute(Map<String, Object> input, ToolContext context);
}
