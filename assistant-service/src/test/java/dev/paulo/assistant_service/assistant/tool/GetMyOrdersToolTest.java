package dev.paulo.assistant_service.assistant.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import dev.paulo.assistant_service.assistant.config.OrdersClientConfig;
import dev.paulo.assistant_service.llm.dto.LlmToolDefinition;
import java.io.IOException;
import java.util.Map;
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
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

@RestClientTest(components = GetMyOrdersTool.class, properties = "orders.base-url=http://localhost:1")
@Import(OrdersClientConfig.class)
class GetMyOrdersToolTest {

    private static final String ORDERS_URL = "http://localhost:1/orders?size=10";
    private static final ToolContext CONTEXT = new ToolContext("token-u1");

    @Autowired
    private GetMyOrdersTool tool;

    @Autowired
    private MockRestServiceServer server;

    @Test
    void execute_validToken_sendsBearerAndPageSize() {
        server.expect(requestTo(ORDERS_URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer token-u1"))
                .andRespond(withSuccess(page("[]"), MediaType.APPLICATION_JSON));

        tool.execute(Map.of(), CONTEXT);

        server.verify();
    }

    @Test
    void execute_ordersReturned_returnsOnlyContentFields() {
        server.expect(requestTo(ORDERS_URL)).andRespond(withSuccess(page("""
                        [{"id": "a1", "customerId": "u1", "status": "PAID",
                          "totalAmount": 35, "createdAt": "2026-12-20T10:00:00Z"}]
                        """), MediaType.APPLICATION_JSON));

        String result = tool.execute(Map.of(), CONTEXT);

        assertThat(result)
                .isEqualTo(
                        "[{\"id\":\"a1\",\"status\":\"PAID\",\"totalAmount\":35,\"createdAt\":\"2026-12-20T10:00:00Z\"}]");
    }

    @Test
    void execute_noOrders_returnsEmptyArray() {
        server.expect(requestTo(ORDERS_URL)).andRespond(withSuccess(page("[]"), MediaType.APPLICATION_JSON));

        String result = tool.execute(Map.of(), CONTEXT);

        assertThat(result).isEqualTo("[]");
    }

    @Test
    void execute_amountWithDecimals_keepsScale() {
        server.expect(requestTo(ORDERS_URL)).andRespond(withSuccess(page("""
                        [{"id": "a1", "status": "PAID", "totalAmount": 59.90, "createdAt": "2026-12-20T10:00:00Z"}]
                        """), MediaType.APPLICATION_JSON));

        String result = tool.execute(Map.of(), CONTEXT);

        assertThat(result).contains("\"totalAmount\":59.90");
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 500})
    void execute_ordersServiceError_throws(int status) {
        server.expect(requestTo(ORDERS_URL)).andRespond(withStatus(HttpStatusCode.valueOf(status)));

        assertThatThrownBy(() -> tool.execute(Map.of(), CONTEXT)).isInstanceOf(RestClientResponseException.class);
    }

    @Test
    void execute_ordersServiceDown_throws() {
        server.expect(requestTo(ORDERS_URL)).andRespond(withException(new IOException("Connection refused")));

        assertThatThrownBy(() -> tool.execute(Map.of(), CONTEXT)).isInstanceOf(ResourceAccessException.class);
    }

    @Test
    void execute_emptyBody_throwsIllegalState() {
        server.expect(requestTo(ORDERS_URL)).andRespond(withSuccess());

        assertThatThrownBy(() -> tool.execute(Map.of(), CONTEXT)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void execute_bodyWithoutContent_throwsIllegalState() {
        server.expect(requestTo(ORDERS_URL)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> tool.execute(Map.of(), CONTEXT)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void definition_always_hasNameEmptySchemaAndPageSizeInDescription() {
        LlmToolDefinition definition = tool.definition();

        assertThat(definition.name()).isEqualTo("get_my_orders");
        assertThat(definition.inputSchema()).isEqualTo(Map.of("type", "object", "properties", Map.of()));
        assertThat(definition.description()).contains("10 most recent");
    }

    private static String page(String content) {
        return """
                {"content": %s, "page": 0, "size": 10, "totalElements": 1, "totalPages": 1}
                """.formatted(content);
    }
}
