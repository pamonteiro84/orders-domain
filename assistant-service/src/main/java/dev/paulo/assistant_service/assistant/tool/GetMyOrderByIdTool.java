package dev.paulo.assistant_service.assistant.tool;

import dev.paulo.assistant_service.llm.dto.LlmToolDefinition;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@Component
public class GetMyOrderByIdTool implements Tool {

    private static final String DESCRIPTION = """
            Returns one order of the authenticated customer by its id. \
            The order has id, status (PENDING, PAID, CANCELLED), totalAmount, createdAt \
            and items (productId, productName, quantity, unitPrice). \
            If you do not know the id, call get_my_orders first. \
            It does not include the cancellation reason or payment details; \
            call get_my_payments for its payment attempts.""";

    private static final Map<String, Object> INPUT_SCHEMA = Map.of(
            "type",
            "object",
            "properties",
            Map.of("orderId", Map.of("type", "string", "description", "The order id, a UUID")),
            "required",
            List.of("orderId"));

    private static final LlmToolDefinition DEFINITION =
            new LlmToolDefinition("get_my_order_by_id", DESCRIPTION, INPUT_SCHEMA);

    static final String INVALID_ID = "orderId must be a UUID. Call get_my_orders to find the id.";
    static final String NOT_FOUND = "No order with this id was found for this customer.";

    private final RestClient restClient;
    private final JsonMapper jsonMapper;

    public GetMyOrderByIdTool(RestClient ordersRestClient, JsonMapper jsonMapper) {
        this.restClient = ordersRestClient;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public LlmToolDefinition definition() {
        return DEFINITION;
    }

    @Override
    public String execute(Map<String, Object> input, ToolContext context) {
        UUID orderId;
        try {
            orderId = UUID.fromString(String.valueOf(input.get("orderId")));
        } catch (IllegalArgumentException ex) {
            return INVALID_ID;
        }

        try {
            OrderDetail order = restClient
                    .get()
                    .uri("/orders/{id}", orderId)
                    .header(HttpHeaders.AUTHORIZATION, context.bearer())
                    .retrieve()
                    .body(OrderDetail.class);

            if (order == null) {
                throw new IllegalStateException("orders-service returned an empty body");
            }

            return jsonMapper.writeValueAsString(order);
        } catch (HttpClientErrorException.NotFound ex) {
            return NOT_FOUND;
        }
    }

    record OrderDetail(String id, String status, BigDecimal totalAmount, String createdAt, List<Item> items) {}

    record Item(String productId, String productName, int quantity, BigDecimal unitPrice) {}
}
