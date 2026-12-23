package dev.paulo.assistant_service.anthropic.client;

import dev.paulo.assistant_service.anthropic.config.AnthropicProperties;
import dev.paulo.assistant_service.anthropic.dto.ContentBlock;
import dev.paulo.assistant_service.anthropic.dto.Message;
import dev.paulo.assistant_service.anthropic.dto.MessagesRequest;
import dev.paulo.assistant_service.anthropic.dto.MessagesResponse;
import dev.paulo.assistant_service.anthropic.dto.ToolDefinition;
import dev.paulo.assistant_service.llm.client.LlmClient;
import dev.paulo.assistant_service.llm.dto.LlmContent;
import dev.paulo.assistant_service.llm.dto.LlmMessage;
import dev.paulo.assistant_service.llm.dto.LlmReply;
import dev.paulo.assistant_service.llm.dto.LlmTool;
import dev.paulo.assistant_service.llm.exception.LlmException;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class AnthropicClient implements LlmClient {

    private final AnthropicProperties properties;
    private final RestClient restClient;

    public AnthropicClient(AnthropicProperties properties, RestClient anthropicRestClient) {
        this.properties = properties;
        this.restClient = anthropicRestClient;
    }

    @Override
    public LlmReply chat(List<LlmMessage> messages, List<LlmTool> tools) {
        MessagesRequest request = new MessagesRequest(
                properties.model(),
                properties.maxTokens(),
                tools.stream().map(this::toDefinition).toList(),
                messages.stream().map(this::toMessage).toList());

        try {
            MessagesResponse response = restClient
                    .post()
                    .uri("/v1/messages")
                    .body(request)
                    .retrieve()
                    .body(MessagesResponse.class);

            return toReply(response);

        } catch (RestClientException ex) {
            throw new LlmException("Anthropic call failed", ex);
        }
    }

    private ToolDefinition toDefinition(LlmTool tool) {
        return new ToolDefinition(tool.name(), tool.description(), tool.inputSchema());
    }

    private Message toMessage(LlmMessage message) {
        String role = switch (message.role()) {
            case USER -> "user";
            case ASSISTANT -> "assistant";
        };

        return new Message(role, message.content().stream().map(this::toBlock).toList());
    }

    private ContentBlock toBlock(LlmContent content) {
        return switch (content) {
            case LlmContent.Text text -> new ContentBlock.TextBlock(text.text());
            case LlmContent.ToolCall toolCall ->
                new ContentBlock.ToolUseBlock(toolCall.id(), toolCall.name(), toolCall.input());
            case LlmContent.ToolResult toolResult ->
                new ContentBlock.ToolResultBlock(toolResult.toolCallId(), toolResult.content(), toolResult.isError());
        };
    }

    private LlmReply toReply(MessagesResponse response) {
        if (response == null
                || response.content() == null
                || response.stopReason() == null
                || response.usage() == null) {
            throw new LlmException("Anthropic response is missing content, stop_reason or usage");
        }

        List<LlmContent> content =
                response.content().stream().flatMap(this::toContent).toList();

        return new LlmReply(
                content,
                toStopReason(response.stopReason()),
                response.usage().inputTokens(),
                response.usage().outputTokens());
    }

    private LlmReply.StopReason toStopReason(String stopReason) {
        return switch (stopReason) {
            case "end_turn", "stop_sequence" -> LlmReply.StopReason.END_TURN;
            case "tool_use" -> LlmReply.StopReason.TOOL_USE;
            case "max_tokens" -> LlmReply.StopReason.MAX_TOKENS;
            default -> LlmReply.StopReason.OTHER;
        };
    }

    private Stream<LlmContent> toContent(ContentBlock block) {
        return switch (block) {
            case ContentBlock.TextBlock text -> Stream.of(new LlmContent.Text(text.text()));
            case ContentBlock.ToolUseBlock toolUse ->
                Stream.of(new LlmContent.ToolCall(toolUse.id(), toolUse.name(), toolUse.input()));
            case ContentBlock.ToolResultBlock toolResult -> Stream.empty();
            case ContentBlock.UnknownBlock unknown -> Stream.empty();
        };
    }
}
