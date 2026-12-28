package dev.paulo.assistant_service.anthropic.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import dev.paulo.assistant_service.anthropic.config.AnthropicConfig;
import dev.paulo.assistant_service.llm.dto.LlmContent;
import dev.paulo.assistant_service.llm.dto.LlmMessage;
import dev.paulo.assistant_service.llm.dto.LlmReply;
import dev.paulo.assistant_service.llm.dto.LlmToolDefinition;
import dev.paulo.assistant_service.llm.exception.LlmException;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.restclient.test.autoconfigure.RestClientTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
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
    private static final String ORDERS_JSON = "[{\"id\":\"a1\",\"status\":\"PAID\"}]";
    private static final List<LlmMessage> QUESTION_ONLY =
            List.of(new LlmMessage(LlmMessage.Role.USER, List.of(new LlmContent.Text(QUESTION))));

    @Autowired
    private AnthropicClient client;

    @Autowired
    private MockRestServiceServer server;

    @Test
    void chat_questionOnly_sendsHeadersAndBodyAndReturnsReply() {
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

        LlmReply reply = client.chat(QUESTION_ONLY, List.of());

        assertThat(reply)
                .isEqualTo(new LlmReply(
                        List.of(new LlmContent.Text("Your order is PENDING")), LlmReply.StopReason.END_TURN, 420, 35));
    }

    @Test
    void chat_toolsAndToolHistory_sendsToolDefinitionsAndToolBlocks() {
        LlmToolDefinition tool = new LlmToolDefinition(
                "get_my_orders", "Lists the customer's orders", Map.of("type", "object", "properties", Map.of()));
        List<LlmMessage> messages = List.of(
                new LlmMessage(LlmMessage.Role.USER, List.of(new LlmContent.Text(QUESTION))),
                new LlmMessage(
                        LlmMessage.Role.ASSISTANT,
                        List.of(
                                new LlmContent.Text("Let me check."),
                                new LlmContent.ToolCall("toolu_01", "get_my_orders", Map.of()))),
                new LlmMessage(
                        LlmMessage.Role.USER, List.of(new LlmContent.ToolResult("toolu_01", ORDERS_JSON, false))));

        server.expect(requestTo(MESSAGES_URL))
                .andExpect(jsonPath("$.tools.length()").value(1))
                .andExpect(jsonPath("$.tools[0].name").value("get_my_orders"))
                .andExpect(jsonPath("$.tools[0].description").value("Lists the customer's orders"))
                .andExpect(jsonPath("$.tools[0].input_schema.type").value("object"))
                .andExpect(jsonPath("$.tools[0].input_schema.properties").isMap())
                .andExpect(jsonPath("$.messages.length()").value(3))
                .andExpect(jsonPath("$.messages[0].role").value("user"))
                .andExpect(jsonPath("$.messages[1].role").value("assistant"))
                .andExpect(jsonPath("$.messages[1].content.length()").value(2))
                .andExpect(jsonPath("$.messages[1].content[0].type").value("text"))
                .andExpect(jsonPath("$.messages[1].content[0].text").value("Let me check."))
                .andExpect(jsonPath("$.messages[1].content[1].type").value("tool_use"))
                .andExpect(jsonPath("$.messages[1].content[1].id").value("toolu_01"))
                .andExpect(jsonPath("$.messages[1].content[1].name").value("get_my_orders"))
                .andExpect(jsonPath("$.messages[1].content[1].input").isMap())
                .andExpect(jsonPath("$.messages[2].role").value("user"))
                .andExpect(jsonPath("$.messages[2].content.length()").value(1))
                .andExpect(jsonPath("$.messages[2].content[0].type").value("tool_result"))
                .andExpect(jsonPath("$.messages[2].content[0].tool_use_id").value("toolu_01"))
                .andExpect(jsonPath("$.messages[2].content[0].content").value(ORDERS_JSON))
                .andExpect(jsonPath("$.messages[2].content[0].is_error").value(false))
                .andRespond(withSuccess("""
                        {
                          "content": [{"type": "text", "text": "Order a1 is PAID"}],
                          "stop_reason": "end_turn",
                          "usage": {"input_tokens": 600, "output_tokens": 12}
                        }
                        """, MediaType.APPLICATION_JSON));

        LlmReply reply = client.chat(messages, List.of(tool));

        assertThat(reply.content()).containsExactly(new LlmContent.Text("Order a1 is PAID"));
    }

    @Test
    void chat_textAndParallelToolUseReply_mapsAllBlocksInOrder() {
        server.expect(requestTo(MESSAGES_URL)).andRespond(withSuccess("""
                        {
                          "content": [
                            {"type": "text", "text": "Let me check."},
                            {"type": "tool_use", "id": "toolu_01", "name": "get_my_orders", "input": {}},
                            {
                              "type": "tool_use",
                              "id": "toolu_02",
                              "name": "get_my_order",
                              "input": {"orderId": "a1", "filter": {"status": "PAID", "limit": 5}}
                            }
                          ],
                          "stop_reason": "tool_use",
                          "usage": {"input_tokens": 420, "output_tokens": 60}
                        }
                        """, MediaType.APPLICATION_JSON));

        LlmReply reply = client.chat(QUESTION_ONLY, List.of());

        LlmContent.ToolCall listOrders = new LlmContent.ToolCall("toolu_01", "get_my_orders", Map.of());
        LlmContent.ToolCall getOrder = new LlmContent.ToolCall(
                "toolu_02", "get_my_order", Map.of("orderId", "a1", "filter", Map.of("status", "PAID", "limit", 5)));
        assertThat(reply.content()).containsExactly(new LlmContent.Text("Let me check."), listOrders, getOrder);
        assertThat(reply.toolCalls()).containsExactly(listOrders, getOrder);
        assertThat(reply.stopReason()).isEqualTo(LlmReply.StopReason.TOOL_USE);
    }

    @Test
    void chat_unknownAndToolResultBlocksBetweenTexts_dropsThem() {
        server.expect(requestTo(MESSAGES_URL)).andRespond(withSuccess("""
                        {
                          "content": [
                            {"type": "text", "text": "Your order "},
                            {"type": "thinking", "thinking": "The status is PENDING", "signature": "abc"},
                            {"type": "tool_result", "tool_use_id": "toolu_01", "content": "[]", "is_error": false},
                            {"type": "text", "text": "is PENDING"}
                          ],
                          "stop_reason": "end_turn",
                          "usage": {"input_tokens": 420, "output_tokens": 35}
                        }
                        """, MediaType.APPLICATION_JSON));

        LlmReply reply = client.chat(QUESTION_ONLY, List.of());

        assertThat(reply.content())
                .containsExactly(new LlmContent.Text("Your order "), new LlmContent.Text("is PENDING"));
    }

    @Test
    void chat_onlyUnknownBlocks_returnsEmptyContentAndNoToolCalls() {
        server.expect(requestTo(MESSAGES_URL)).andRespond(withSuccess("""
                        {
                          "content": [
                            {"type": "thinking", "thinking": "The status is PENDING", "signature": "abc"},
                            {"type": "redacted_thinking", "data": "xyz"}
                          ],
                          "stop_reason": "end_turn",
                          "usage": {"input_tokens": 420, "output_tokens": 35}
                        }
                        """, MediaType.APPLICATION_JSON));

        LlmReply reply = client.chat(QUESTION_ONLY, List.of());

        assertThat(reply.content()).isEmpty();
        assertThat(reply.toolCalls()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "end_turn, END_TURN",
        "stop_sequence, END_TURN",
        "tool_use, TOOL_USE",
        "max_tokens, MAX_TOKENS",
        "refusal, OTHER",
        "pause_turn, OTHER",
        "something_new, OTHER"
    })
    void chat_stopReason_mapsToNeutralStopReason(String apiStopReason, LlmReply.StopReason expected) {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(withSuccess("""
                        {
                          "content": [{"type": "text", "text": "Your order is PENDING"}],
                          "stop_reason": "%s",
                          "usage": {"input_tokens": 420, "output_tokens": 35}
                        }
                        """.formatted(apiStopReason), MediaType.APPLICATION_JSON));

        LlmReply reply = client.chat(QUESTION_ONLY, List.of());

        assertThat(reply.stopReason()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 429, 500, 529})
    void chat_errorStatus_throwsLlmException(int status) {
        server.expect(requestTo(MESSAGES_URL))
                .andRespond(withStatus(HttpStatusCode.valueOf(status))
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("""
                                {"type": "error", "error": {"type": "some_error", "message": "Something failed"}}
                                """));

        assertThatThrownBy(() -> client.chat(QUESTION_ONLY, List.of()))
                .isInstanceOf(LlmException.class)
                .hasCauseInstanceOf(RestClientResponseException.class);
    }

    @Test
    void chat_connectionFailure_throwsLlmException() {
        server.expect(requestTo(MESSAGES_URL)).andRespond(withException(new IOException("Connection refused")));

        assertThatThrownBy(() -> client.chat(QUESTION_ONLY, List.of()))
                .isInstanceOf(LlmException.class)
                .hasCauseInstanceOf(ResourceAccessException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"""
                {"stop_reason": "end_turn", "usage": {"input_tokens": 420, "output_tokens": 35}}
                """, """
                {"content": [], "usage": {"input_tokens": 420, "output_tokens": 35}}
                """, """
                {"content": [], "stop_reason": "end_turn"}
                """})
    void chat_responseMissingRequiredField_throwsLlmException(String body) {
        server.expect(requestTo(MESSAGES_URL)).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.chat(QUESTION_ONLY, List.of())).isInstanceOf(LlmException.class);
    }
}
