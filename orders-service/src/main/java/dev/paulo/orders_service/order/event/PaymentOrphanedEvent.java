package dev.paulo.orders_service.order.event;

import dev.paulo.orders_service.common.event.DomainEvent;
import dev.paulo.orders_service.order.domain.Order;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentOrphanedEvent(
        UUID eventId, String type, Instant occurredAt, UUID orderId, UUID paymentId, UUID customerId, BigDecimal amount)
        implements DomainEvent {

    public static final String TYPE = "payment.orphaned.v1";

    public static PaymentOrphanedEvent from(Order order, UUID paymentId, BigDecimal amount) {
        return new PaymentOrphanedEvent(
                UUID.randomUUID(), TYPE, Instant.now(), order.getId(), paymentId, order.getCustomerId(), amount);
    }

    @Override
    public UUID aggregateId() {
        return orderId;
    }
}
