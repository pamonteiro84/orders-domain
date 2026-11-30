package dev.paulo.payments_service.order_view.listener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.paulo.payments_service.TestcontainersConfiguration;
import dev.paulo.payments_service.inbox.repository.ProcessedEventRepository;
import dev.paulo.payments_service.order_view.domain.OrderView;
import dev.paulo.payments_service.order_view.domain.OrderViewStatus;
import dev.paulo.payments_service.order_view.repository.OrderViewRepository;
import dev.paulo.payments_service.payment.domain.Payment;
import dev.paulo.payments_service.payment.domain.PaymentStatus;
import dev.paulo.payments_service.payment.repository.PaymentRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class OrderEventsListenerTest {

    private static final String TOPIC = "orders";
    private static final String DLT = "orders-dlt";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private ConsumerFactory<String, String> consumerFactory;

    @Autowired
    private OrderViewRepository orderViews;

    @Autowired
    private ProcessedEventRepository processedEvents;

    @Autowired
    private PaymentRepository payments;

    private final UUID orderId = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();

    @Test
    void on_orderCreated_insertsPendingOrderViewWithAmount() throws Exception {
        UUID eventId = UUID.randomUUID();

        send(created(eventId));

        OrderView order = awaitOrderView();
        assertThat(order.getStatus()).isEqualTo(OrderViewStatus.PENDING);
        assertThat(order.getCustomerId()).isEqualTo(customerId);
        assertThat(order.getAmount()).isEqualByComparingTo("39.99");
        assertThat(processedEvents.existsById(eventId)).isTrue();
    }

    @Test
    void on_orderCancelled_cancelsPendingOrderView() throws Exception {
        send(created(UUID.randomUUID()));
        send(cancelled(UUID.randomUUID()));

        await().atMost(TIMEOUT).until(this::currentStatus, status -> status == OrderViewStatus.CANCELLED);
    }

    @Test
    void on_orderCancelledForPaidOrder_keepsItPaid() throws Exception {
        UUID cancelledId = UUID.randomUUID();
        orderViews.save(new OrderView(orderId, customerId, new BigDecimal("39.99"), OrderViewStatus.PAID));

        send(cancelled(cancelledId));
        await().atMost(TIMEOUT).until(() -> processedEvents.existsById(cancelledId));

        assertThat(currentStatus()).isEqualTo(OrderViewStatus.PAID);
    }

    @Test
    void on_paymentOrphaned_cancelsViewAndMarksPaymentRefundNeeded() throws Exception {
        orderViews.save(new OrderView(orderId, customerId, new BigDecimal("39.99"), OrderViewStatus.PAID));
        Payment payment =
                payments.save(new Payment(orderId, customerId, new BigDecimal("39.99"), PaymentStatus.SUCCEEDED));
        UUID orphanedId = UUID.randomUUID();

        send(orphaned(orphanedId, payment.getId()));
        await().atMost(TIMEOUT).until(() -> processedEvents.existsById(orphanedId));

        assertThat(currentStatus()).isEqualTo(OrderViewStatus.CANCELLED);
        Payment updated = payments.findById(payment.getId()).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(PaymentStatus.REFUND_NEEDED);
        assertThat(updated.getUpdatedAt()).isAfter(updated.getCreatedAt());
    }

    @Test
    void on_paymentOrphanedForFailedPayment_keepsItFailedAndKeepsConsuming() throws Exception {
        orderViews.save(new OrderView(orderId, customerId, new BigDecimal("39.99"), OrderViewStatus.PENDING));
        Payment payment =
                payments.save(new Payment(orderId, customerId, new BigDecimal("39.99"), PaymentStatus.FAILED));
        UUID orphanedId = UUID.randomUUID();

        send(orphaned(orphanedId, payment.getId()));
        await().atMost(TIMEOUT).until(() -> processedEvents.existsById(orphanedId));

        assertThat(payments.findById(payment.getId()).orElseThrow().getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(currentStatus()).isEqualTo(OrderViewStatus.PENDING);
    }

    @Test
    void on_paymentOrphanedForUnknownPayment_isRecordedAndIgnored() throws Exception {
        orderViews.save(new OrderView(orderId, customerId, new BigDecimal("39.99"), OrderViewStatus.PAID));
        UUID orphanedId = UUID.randomUUID();

        send(orphaned(orphanedId, UUID.randomUUID()));
        await().atMost(TIMEOUT).until(() -> processedEvents.existsById(orphanedId));

        assertThat(currentStatus()).isEqualTo(OrderViewStatus.CANCELLED);
    }

    @Test
    void on_sameEventTwice_appliesItOnlyOnce() throws Exception {
        UUID createdId = UUID.randomUUID();
        UUID marker = UUID.randomUUID();
        send(created(createdId));
        send(cancelled(UUID.randomUUID()));
        await().atMost(TIMEOUT).until(this::currentStatus, status -> status == OrderViewStatus.CANCELLED);

        send(created(createdId));
        send(unknownType(marker));
        await().atMost(TIMEOUT).until(() -> processedEvents.existsById(marker));

        assertThat(currentStatus()).isEqualTo(OrderViewStatus.CANCELLED);
        assertThat(processedEvents.existsById(createdId)).isTrue();
    }

    @Test
    void on_brokenEvent_goesToDltAndKeepsConsuming() throws Exception {
        UUID brokenId = UUID.randomUUID();

        send(withoutOrderId(brokenId));
        send(created(UUID.randomUUID()));

        awaitOrderView();
        assertThat(processedEvents.existsById(brokenId)).isFalse();
        awaitInDlt(brokenId);
    }

    private void awaitInDlt(UUID eventId) {
        try (Consumer<String, String> consumer = consumerFactory.createConsumer("dlt-" + UUID.randomUUID(), null)) {
            consumer.subscribe(List.of(DLT));
            List<String> values = new ArrayList<>();
            await().atMost(TIMEOUT).pollInSameThread().until(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(record -> values.add(record.value()));
                return values.stream().anyMatch(value -> value.contains(eventId.toString()));
            });
        }
    }

    private void send(String event) throws Exception {
        kafka.send(TOPIC, orderId.toString(), event).get(10, TimeUnit.SECONDS);
    }

    private OrderView awaitOrderView() {
        return await().atMost(TIMEOUT)
                .until(() -> orderViews.findById(orderId), Optional::isPresent)
                .orElseThrow();
    }

    private OrderViewStatus currentStatus() {
        return orderViews.findById(orderId).map(OrderView::getStatus).orElse(null);
    }

    private String created(UUID eventId) {
        return """
                {"eventId": "%s", "type": "order.created.v1", "occurredAt": "2026-11-12T10:00:00Z",
                 "orderId": "%s", "customerId": "%s", "amount": 39.99}
                """.formatted(eventId, orderId, customerId);
    }

    private String cancelled(UUID eventId) {
        return """
                {"eventId": "%s", "type": "order.cancelled.v1", "occurredAt": "2026-11-12T10:05:00Z",
                 "orderId": "%s", "customerId": "%s"}
                """.formatted(eventId, orderId, customerId);
    }

    private String orphaned(UUID eventId, UUID paymentId) {
        return """
                {"eventId": "%s", "type": "payment.orphaned.v1", "occurredAt": "2026-11-30T10:00:00Z",
                 "orderId": "%s", "paymentId": "%s", "customerId": "%s", "amount": 39.99}
                """.formatted(eventId, orderId, paymentId, customerId);
    }

    private String withoutOrderId(UUID eventId) {
        return """
                {"eventId": "%s", "type": "order.created.v1", "occurredAt": "2026-11-12T10:00:00Z",
                 "customerId": "%s", "amount": 39.99}
                """.formatted(eventId, customerId);
    }

    private String unknownType(UUID eventId) {
        return """
                {"eventId": "%s", "type": "order.unknown.v1", "occurredAt": "2026-11-12T10:10:00Z",
                 "orderId": "%s"}
                """.formatted(eventId, orderId);
    }
}
