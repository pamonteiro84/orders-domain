package dev.paulo.orders_service.order.listener;

import dev.paulo.orders_service.common.event.EventPublisher;
import dev.paulo.orders_service.inbox.repository.ProcessedEventRepository;
import dev.paulo.orders_service.order.cache.OrderCache;
import dev.paulo.orders_service.order.event.PaymentOrphanedEvent;
import dev.paulo.orders_service.order.repository.OrderRepository;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class PaymentEventsListener {

    private static final String TOPIC = "payments";
    private static final String SUCCEEDED = "payment.succeeded.v1";
    private static final String FAILED = "payment.failed.v1";

    private final OrderRepository orders;
    private final ProcessedEventRepository processedEvents;
    private final EventPublisher events;
    private final JsonMapper jsonMapper;
    private final OrderCache cache;

    public PaymentEventsListener(
            OrderRepository orders,
            ProcessedEventRepository processedEvents,
            EventPublisher events,
            JsonMapper jsonMapper,
            OrderCache cache) {
        this.orders = orders;
        this.processedEvents = processedEvents;
        this.events = events;
        this.jsonMapper = jsonMapper;
        this.cache = cache;
    }

    @KafkaListener(topics = TOPIC)
    @Transactional
    public void on(String message) {
        JsonNode event = jsonMapper.readTree(message);
        UUID eventId = UUID.fromString(event.get("eventId").asString());

        if (processedEvents.markProcessed(eventId) == 0) {
            return;
        }

        switch (event.get("type").asString()) {
            case SUCCEEDED -> applySucceeded(event);
            case FAILED -> {}
            default -> {}
        }
    }

    private void applySucceeded(JsonNode event) {
        orders.findById(UUID.fromString(event.get("orderId").asString())).ifPresent(order -> {
            switch (order.getStatus()) {
                case PENDING -> {
                    order.markPaid();
                    cache.evictAfterCommit(order.getId());
                }
                case CANCELLED ->
                    events.publish(PaymentOrphanedEvent.from(
                            order,
                            UUID.fromString(event.get("paymentId").asString()),
                            event.get("amount").decimalValue()));
                case PAID -> {}
            }
        });
    }
}
