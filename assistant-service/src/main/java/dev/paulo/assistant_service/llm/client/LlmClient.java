package dev.paulo.assistant_service.llm.client;

import dev.paulo.assistant_service.llm.dto.LlmReply;

public interface LlmClient {

    LlmReply ask(String question);
}
