package dev.paulo.assistant_service.anthropic.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.Map;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type", defaultImpl = ContentBlock.UnknownBlock.class)
@JsonSubTypes({
    @JsonSubTypes.Type(value = ContentBlock.TextBlock.class, name = "text"),
    @JsonSubTypes.Type(value = ContentBlock.ToolUseBlock.class, name = "tool_use"),
    @JsonSubTypes.Type(value = ContentBlock.ToolResultBlock.class, name = "tool_result")
})
public sealed interface ContentBlock {

    record TextBlock(String text) implements ContentBlock {}

    record ToolUseBlock(String id, String name, Map<String, Object> input) implements ContentBlock {}

    record ToolResultBlock(
            @JsonProperty("tool_use_id") String toolUseId,
            String content,
            @JsonProperty("is_error") boolean isError) implements ContentBlock {}

    record UnknownBlock() implements ContentBlock {}
}
