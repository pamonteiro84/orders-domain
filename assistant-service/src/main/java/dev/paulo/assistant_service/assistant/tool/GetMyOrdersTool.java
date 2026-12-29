package dev.paulo.assistant_service.assistant.tool;

import dev.paulo.assistant_service.llm.dto.LlmToolDefinition;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@Component
public class GetMyOrdersTool implements Tool {

    private static final int PAGE_SIZE = 10;

    private static final String DESCRIPTION = """
            Returns the %d most recent orders of the authenticated customer, newest first. \
            Each order has id, status (PENDING, PAID, CANCELLED), totalAmount and createdAt. \
            Use it for questions about the customer's orders or to find an order id. \
            It does not include items or the cancellation reason; \
            call get_my_order_by_id for the items of one order.""".formatted(PAGE_SIZE);

    private static final Map<String, Object> INPUT_SCHEMA = Map.of("type", "object", "properties", Map.of());

    private static final LlmToolDefinition DEFINITION =
            new LlmToolDefinition("get_my_orders", DESCRIPTION, INPUT_SCHEMA);

    private final RestClient restClient;
    private final JsonMapper jsonMapper;

    public GetMyOrdersTool(RestClient ordersRestClient, JsonMapper jsonMapper) {
        this.restClient = ordersRestClient;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public LlmToolDefinition definition() {
        return DEFINITION;
    }

    @Override
    public String execute(Map<String, Object> input, ToolContext context) {
        OrdersPage page = restClient
                .get()
                .uri("/orders?size={size}", PAGE_SIZE)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + context.token())
                .retrieve()
                .body(OrdersPage.class);

        if (page == null || page.content() == null) {
            throw new IllegalStateException("orders-service returned an empty body");
        }

        return jsonMapper.writeValueAsString(page.content());
    }

    record OrdersPage(List<OrderSummary> content) {}

    record OrderSummary(String id, String status, BigDecimal totalAmount, String createdAt) {}
}
