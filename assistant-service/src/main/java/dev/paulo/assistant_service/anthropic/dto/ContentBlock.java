package dev.paulo.assistant_service.anthropic.dto;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type", defaultImpl = ContentBlock.UnknownBlock.class)
@JsonSubTypes(@JsonSubTypes.Type(value = ContentBlock.TextBlock.class, name = "text"))
public sealed interface ContentBlock {

    record TextBlock(String text) implements ContentBlock {}

    record UnknownBlock() implements ContentBlock {}
}
