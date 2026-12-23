package dev.paulo.assistant_service.anthropic.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import dev.paulo.assistant_service.anthropic.config.AnthropicConfig;
import dev.paulo.assistant_service.llm.dto.LlmReply;
import dev.paulo.assistant_service.llm.exception.LlmException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.restclient.test.autoconfigure.RestClientTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClientResponseException;

@RestClientTest(
        components = AnthropicClient.class,
        properties = {
            "anthropic.api-key=test-key",
            "anthropic.base-url=http://localhost:1",
            "anthropic.version=test-version",
            "anthropic.model=test-model",
            "anthropic.max-tokens=50"
        })
@Import(AnthropicConfig.class)
class AnthropicClientTest {

    private static final String MESSAGES_URL = "http://localhost:1/v1/messages";
    private static final String QUESTION = "Where is my order?";

    @Autowired
    private AnthropicClient client;

    @Autowired
    private MockRestServiceServer server;

    @Test
    void ask_validQuestion_sendsHeadersAndBodyAndReturnsReply() {
        server.expect(requestTo(MESSAGES_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-api-key", "test-key"))
                .andExpect(header("anthropic-version", "test-version"))
                .andExpect(jsonPath("$.model").value("test-model"))
                .andExpect(jsonPath("$.max_tokens").value(50))
                .andExpect(jsonPath("$.messages.length()").value(1))
                .andExpect(jsonPath("$.messages[0].role").value("user"))
                .andExpect(jsonPath("$.messages[0].content.length()").value(1))
                .andExpect(jsonPath("$.messages[0].content[0].type").value("text"))
                .andExpect(jsonPath("$.messages[0].content[0].text").value(QUESTION))
                .andExpect(jsonPath("$.tools").doesNotExist())
                .andRespond(withSuccess("""
                        {
                          "id": "msg_1",
                          "type": "message",
                          "role": "assistant",
                          "model": "test-model",
                          "content": [{"type": "text", "text": "Your order is PENDING"}],
                          "stop_reason": "end_turn",
                          "stop_sequence": null,
                          "usage": {"input_tokens": 420, "output_tokens": 35, "cache_read_input_tokens": 0}
                        }
                        """, MediaType.APPLICATION_JSON));

        LlmReply reply = client.ask(QUESTION);

        assertThat(reply).isEqualTo(new LlmReply("Your order is PENDING", false, 420, 35));
    }

    @Test
    void ask_unknownBlockBetweenTexts_joinsOnlyTexts() {
        server.expect(requestTo(MESSAGES_URL)).andRespond(withSuccess("""
                        {
                          "content": [
                            {"type": "text", "text": "Your order "},
                            {"type": "thinking", "thinking": "The status is PENDING", "signature": "abc"},
                            {"type": "text", "text": "is PENDING"}
                          ],
                          "stop_reason": "end_turn",
                          "usage": {"input_tokens": 420, "output_tokens": 35}
                        }
                        """, MediaType.APPLICATION_JSON));

        LlmReply reply = client.ask(QUESTION);

        assertThat(reply.text()).isEqualTo("Your order is PENDING");
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 429, 500, 529})
    void ask_errorStatus_throwsLlmException(int status) {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(withStatus(HttpStatusCode.valueOf(status))
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("""
                                {"type": "error", "error": {"type": "some_error", "message": "Something failed"}}
                                """));

        assertThatThrownBy(() -> client.ask(QUESTION))
                .isInstanceOf(LlmException.class)
                .hasCauseInstanceOf(RestClientResponseException.class);
    }
}
