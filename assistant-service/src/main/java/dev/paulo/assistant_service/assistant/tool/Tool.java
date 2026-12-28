package dev.paulo.assistant_service.assistant.tool;

import dev.paulo.assistant_service.llm.dto.LlmTool;
import java.util.Map;

public interface Tool {

    LlmTool definition();

    String execute(Map<String, Object> input, ToolContext context);
}
