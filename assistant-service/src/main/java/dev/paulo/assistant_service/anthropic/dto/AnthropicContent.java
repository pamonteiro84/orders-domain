package dev.paulo.assistant_service.anthropic.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.Map;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type", defaultImpl = AnthropicContent.UnknownBlock.class)
@JsonSubTypes({
    @JsonSubTypes.Type(value = AnthropicContent.TextBlock.class, name = "text"),
    @JsonSubTypes.Type(value = AnthropicContent.ToolUseBlock.class, name = "tool_use"),
    @JsonSubTypes.Type(value = AnthropicContent.ToolResultBlock.class, name = "tool_result")
})
public sealed interface AnthropicContent {

    record TextBlock(String text) implements AnthropicContent {}

    record ToolUseBlock(String id, String name, Map<String, Object> input) implements AnthropicContent {}

    record ToolResultBlock(
            @JsonProperty("tool_use_id") String toolUseId,
            String content,
            @JsonProperty("is_error") boolean isError) implements AnthropicContent {}

    record UnknownBlock() implements AnthropicContent {}
}
