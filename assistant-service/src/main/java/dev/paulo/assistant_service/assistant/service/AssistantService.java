package dev.paulo.assistant_service.assistant.service;

import dev.paulo.assistant_service.assistant.exception.ToolLoopLimitExceededException;
import dev.paulo.assistant_service.assistant.tool.Tool;
import dev.paulo.assistant_service.assistant.tool.ToolContext;
import dev.paulo.assistant_service.llm.client.LlmClient;
import dev.paulo.assistant_service.llm.dto.LlmContent;
import dev.paulo.assistant_service.llm.dto.LlmMessage;
import dev.paulo.assistant_service.llm.dto.LlmMessage.Role;
import dev.paulo.assistant_service.llm.dto.LlmReply;
import dev.paulo.assistant_service.llm.dto.LlmReply.StopReason;
import dev.paulo.assistant_service.llm.dto.LlmToolDefinition;
import dev.paulo.assistant_service.llm.exception.LlmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class AssistantService {

    private static final Logger LOG = LoggerFactory.getLogger(AssistantService.class);
    private static final int MAX_ITERATIONS = 5;
    private static final String TOOL_ERROR = "The tool failed. Tell the customer this data is unavailable right now.";

    private final LlmClient llmClient;
    private final Map<String, Tool> toolsByName;
    private final List<LlmToolDefinition> definitions;

    public AssistantService(LlmClient llmClient, List<Tool> tools) {
        this.llmClient = llmClient;
        this.toolsByName = tools.stream()
                .collect(Collectors.toUnmodifiableMap(tool -> tool.definition().name(), Function.identity()));
        this.definitions = tools.stream().map(Tool::definition).toList();
    }

    public String answer(String question, ToolContext context) {
        List<LlmMessage> messages = new ArrayList<>();
        messages.add(new LlmMessage(Role.USER, List.of(new LlmContent.Text(question))));

        for (int i = 0; i < MAX_ITERATIONS; i++) {
            LlmReply reply = llmClient.chat(List.copyOf(messages), definitions);
            if (reply.stopReason() == StopReason.END_TURN) {
                String text = text(reply);
                if (text.isBlank()) {
                    throw new LlmException("End turn without text");
                }
                return text;
            }
            if (reply.stopReason() != StopReason.TOOL_USE) {
                throw new LlmException("Unexpected stop reason: " + reply.stopReason());
            }
            if (reply.toolCalls().isEmpty()) {
                throw new LlmException("Tool use reply without tool calls");
            }
            messages.add(new LlmMessage(Role.ASSISTANT, reply.content()));
            List<LlmContent> results =
                    reply.toolCalls().stream().map(call -> run(call, context)).toList();
            messages.add(new LlmMessage(Role.USER, results));
        }
        throw new ToolLoopLimitExceededException(MAX_ITERATIONS);
    }

    private LlmContent run(LlmContent.ToolCall call, ToolContext context) {
        Tool tool = toolsByName.get(call.name());
        if (tool == null) {
            return new LlmContent.ToolResult(call.id(), "Unknown tool: " + call.name(), true);
        }
        try {
            return new LlmContent.ToolResult(call.id(), tool.execute(call.input(), context), false);
        } catch (RuntimeException ex) {
            LOG.warn("Tool {} failed", call.name(), ex);
            return new LlmContent.ToolResult(call.id(), TOOL_ERROR, true);
        }
    }

    private static String text(LlmReply reply) {
        return reply.content().stream()
                .filter(LlmContent.Text.class::isInstance)
                .map(LlmContent.Text.class::cast)
                .map(LlmContent.Text::text)
                .collect(Collectors.joining("\n"));
    }
}
