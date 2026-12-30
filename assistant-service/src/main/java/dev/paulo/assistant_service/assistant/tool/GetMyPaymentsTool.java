package dev.paulo.assistant_service.assistant.tool;

import dev.paulo.assistant_service.llm.dto.LlmToolDefinition;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@Component
public class GetMyPaymentsTool implements Tool {

    private static final String DESCRIPTION = """
            Returns the payment attempts of one order of the authenticated customer, oldest first. \
            Each payment has id, status, amount and createdAt. Status is SUCCEEDED, FAILED, \
            or REFUND_NEEDED (paid after the order was cancelled; the customer should contact support \
            for the refund). \
            An order can have several attempts, such as a FAILED one followed by a SUCCEEDED one. \
            An empty list means no payment was found for this order. \
            If you do not know the order id, call get_my_orders first.""";

    private static final Map<String, Object> INPUT_SCHEMA = Map.of(
            "type",
            "object",
            "properties",
            Map.of("orderId", Map.of("type", "string", "description", "The order id, a UUID")),
            "required",
            List.of("orderId"));

    private static final LlmToolDefinition DEFINITION =
            new LlmToolDefinition("get_my_payments", DESCRIPTION, INPUT_SCHEMA);

    private static final ParameterizedTypeReference<List<Payment>> PAYMENTS = new ParameterizedTypeReference<>() {};

    static final String INVALID_ID = "orderId must be a UUID. Call get_my_orders to find the id.";

    private final RestClient restClient;
    private final JsonMapper jsonMapper;

    public GetMyPaymentsTool(RestClient paymentsRestClient, JsonMapper jsonMapper) {
        this.restClient = paymentsRestClient;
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

        List<Payment> payments = restClient
                .get()
                .uri("/payments?orderId={orderId}", orderId)
                .header(HttpHeaders.AUTHORIZATION, context.bearer())
                .retrieve()
                .body(PAYMENTS);

        if (payments == null) {
            throw new IllegalStateException("payments-service returned an empty body");
        }

        return jsonMapper.writeValueAsString(payments);
    }

    record Payment(String id, String status, BigDecimal amount, String createdAt) {}
}
