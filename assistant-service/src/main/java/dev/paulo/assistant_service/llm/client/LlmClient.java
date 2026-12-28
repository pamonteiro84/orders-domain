package dev.paulo.assistant_service.llm.client;

import dev.paulo.assistant_service.llm.dto.LlmMessage;
import dev.paulo.assistant_service.llm.dto.LlmReply;
import dev.paulo.assistant_service.llm.dto.LlmToolDefinition;
import java.util.List;

public interface LlmClient {

    LlmReply chat(List<LlmMessage> messages, List<LlmToolDefinition> tools);
}
