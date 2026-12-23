package dev.paulo.assistant_service.anthropic.client;

import dev.paulo.assistant_service.anthropic.config.AnthropicProperties;
import dev.paulo.assistant_service.anthropic.dto.ContentBlock;
import dev.paulo.assistant_service.anthropic.dto.Message;
import dev.paulo.assistant_service.anthropic.dto.MessagesRequest;
import dev.paulo.assistant_service.anthropic.dto.MessagesResponse;
import dev.paulo.assistant_service.llm.client.LlmClient;
import dev.paulo.assistant_service.llm.dto.LlmReply;
import dev.paulo.assistant_service.llm.exception.LlmException;
import java.util.List;
import java.util.stream.Collectors;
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
    public LlmReply ask(String question) {
        MessagesRequest request = new MessagesRequest(
                properties.model(),
                properties.maxTokens(),
                List.of(),
                List.of(new Message("user", List.of(new ContentBlock.TextBlock(question)))));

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

    private LlmReply toReply(MessagesResponse response) {
        String text = response.content().stream()
                .filter(block -> block instanceof ContentBlock.TextBlock)
                .map(block -> ((ContentBlock.TextBlock) block).text())
                .collect(Collectors.joining());

        return new LlmReply(
                text,
                "max_tokens".equals(response.stopReason()),
                response.usage().inputTokens(),
                response.usage().outputTokens());
    }
}
