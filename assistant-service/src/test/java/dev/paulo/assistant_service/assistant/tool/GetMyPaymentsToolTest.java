package dev.paulo.assistant_service.assistant.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import dev.paulo.assistant_service.assistant.config.PaymentsClientConfig;
import dev.paulo.assistant_service.llm.dto.LlmToolDefinition;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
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

@RestClientTest(components = GetMyPaymentsTool.class, properties = "payments.base-url=http://localhost:1")
@Import(PaymentsClientConfig.class)
class GetMyPaymentsToolTest {

    private static final String ORDER_ID = "3f2a9c1e-7b4d-4e8a-9f1c-2d6b8e0a5c73";
    private static final String PAYMENTS_URL = "http://localhost:1/payments?orderId=" + ORDER_ID;
    private static final Map<String, Object> INPUT = Map.of("orderId", ORDER_ID);
    private static final ToolContext CONTEXT = new ToolContext("token-u1");

    @Autowired
    private GetMyPaymentsTool tool;

    @Autowired
    private MockRestServiceServer server;

    @Test
    void execute_validId_sendsBearerAndOrderIdQuery() {
        server.expect(requestTo(PAYMENTS_URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer token-u1"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        tool.execute(INPUT, CONTEXT);

        server.verify();
    }

    @Test
    void execute_paymentsReturned_returnsOnlyMappedFieldsInOrder() {
        server.expect(requestTo(PAYMENTS_URL))
                .andRespond(withSuccess("""
                        [{"id": "p1", "orderId": "%1$s", "status": "FAILED", "amount": 39.99,
                          "createdAt": "2026-12-20T10:00:00Z"},
                         {"id": "p2", "orderId": "%1$s", "status": "SUCCEEDED", "amount": 39.99,
                          "createdAt": "2026-12-20T10:05:00Z"}]
                        """.formatted(ORDER_ID), MediaType.APPLICATION_JSON));

        String result = tool.execute(INPUT, CONTEXT);

        assertThat(result)
                .isEqualTo("[{\"id\":\"p1\",\"status\":\"FAILED\",\"amount\":39.99,"
                        + "\"createdAt\":\"2026-12-20T10:00:00Z\"},"
                        + "{\"id\":\"p2\",\"status\":\"SUCCEEDED\",\"amount\":39.99,"
                        + "\"createdAt\":\"2026-12-20T10:05:00Z\"}]");
    }

    @Test
    void execute_noPayments_returnsEmptyArray() {
        server.expect(requestTo(PAYMENTS_URL)).andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        String result = tool.execute(INPUT, CONTEXT);

        assertThat(result).isEqualTo("[]");
    }

    @ParameterizedTest
    @MethodSource("invalidInputs")
    void execute_invalidOrMissingId_returnsInvalidIdWithoutCall(Map<String, Object> input) {
        String result = tool.execute(input, CONTEXT);

        assertThat(result).isEqualTo(GetMyPaymentsTool.INVALID_ID);
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 500})
    void execute_paymentsServiceError_throws(int status) {
        server.expect(requestTo(PAYMENTS_URL)).andRespond(withStatus(HttpStatusCode.valueOf(status)));

        assertThatThrownBy(() -> tool.execute(INPUT, CONTEXT)).isInstanceOf(RestClientResponseException.class);
    }

    @Test
    void execute_paymentsServiceUnreachable_throws() {
        server.expect(requestTo(PAYMENTS_URL)).andRespond(withException(new IOException("Connection refused")));

        assertThatThrownBy(() -> tool.execute(INPUT, CONTEXT)).isInstanceOf(ResourceAccessException.class);
    }

    @Test
    void execute_emptyBody_throwsIllegalState() {
        server.expect(requestTo(PAYMENTS_URL)).andRespond(withSuccess());

        assertThatThrownBy(() -> tool.execute(INPUT, CONTEXT)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void definition_always_requiresOrderId() {
        LlmToolDefinition definition = tool.definition();

        assertThat(definition.name()).isEqualTo("get_my_payments");
        assertThat(definition.inputSchema()).containsEntry("required", List.of("orderId"));
    }

    static Stream<Map<String, Object>> invalidInputs() {
        return Stream.of(Map.of("orderId", "azul"), Map.of(), Map.of("orderId", 123));
    }
}
