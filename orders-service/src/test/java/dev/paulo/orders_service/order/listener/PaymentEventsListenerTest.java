package dev.paulo.orders_service.order.listener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import dev.paulo.orders_service.TestcontainersConfiguration;
import dev.paulo.orders_service.inbox.repository.ProcessedEventRepository;
import dev.paulo.orders_service.order.cache.OrderCache;
import dev.paulo.orders_service.order.domain.Order;
import dev.paulo.orders_service.order.domain.OrderStatus;
import dev.paulo.orders_service.order.event.PaymentOrphanedEvent;
import dev.paulo.orders_service.order.repository.OrderRepository;
import dev.paulo.orders_service.order.service.OrderService;
import dev.paulo.orders_service.outbox.domain.OutboxEvent;
import dev.paulo.orders_service.outbox.repository.OutboxEventRepository;
import dev.paulo.orders_service.user.domain.User;
import dev.paulo.orders_service.user.repository.UserRepository;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class PaymentEventsListenerTest {

    private static final String TOPIC = "payments";
    private static final String DLT = "payments-dlt";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private ConsumerFactory<String, String> consumerFactory;

    @Autowired
    private OrderRepository orders;

    @Autowired
    private UserRepository users;

    @Autowired
    private ProcessedEventRepository processedEvents;

    @Autowired
    private OutboxEventRepository outbox;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private OrderService orderService;

    @MockitoSpyBean
    private StringRedisTemplate redis;

    @MockitoSpyBean
    private OrderCache cache;

    @Test
    void on_paymentSucceeded_marksPendingOrderPaid() throws Exception {
        UUID orderId = pendingOrder();
        UUID eventId = UUID.randomUUID();

        send(orderId, succeeded(eventId, orderId));

        await().atMost(TIMEOUT).until(() -> statusOf(orderId), status -> status == OrderStatus.PAID);
        assertThat(processedEvents.existsById(eventId)).isTrue();
    }

    @Test
    void on_paymentSucceeded_evictsCachedOrder() throws Exception {
        UUID orderId = pendingOrder();
        redis.opsForValue().set("order:" + orderId, "stale");

        send(orderId, succeeded(UUID.randomUUID(), orderId));

        await().atMost(TIMEOUT).until(() -> !redis.hasKey("order:" + orderId));
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void on_paymentSucceededWithRedisDown_marksOrderPaid() throws Exception {
        UUID orderId = pendingOrder();
        UUID eventId = UUID.randomUUID();
        doThrow(new QueryTimeoutException("redis down")).when(redis).delete(anyString());

        send(orderId, succeeded(eventId, orderId));

        await().atMost(TIMEOUT).untilAsserted(() -> verify(redis).delete("order:" + orderId));
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.PAID);
        assertThat(processedEvents.existsById(eventId)).isTrue();
    }

    @Test
    void on_paymentFailed_keepsOrderPending() throws Exception {
        UUID orderId = pendingOrder();
        UUID eventId = UUID.randomUUID();

        send(orderId, failed(eventId, orderId));

        await().atMost(TIMEOUT).until(() -> processedEvents.existsById(eventId));
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    void on_sameEventIdTwice_appliesItOnlyOnce() throws Exception {
        UUID first = pendingOrder();
        UUID second = pendingOrder();
        UUID eventId = UUID.randomUUID();
        UUID marker = UUID.randomUUID();
        send(first, succeeded(eventId, first));
        await().atMost(TIMEOUT).until(() -> statusOf(first), status -> status == OrderStatus.PAID);

        send(second, succeeded(eventId, second));
        send(second, failed(marker, second));
        await().atMost(TIMEOUT).until(() -> processedEvents.existsById(marker));

        assertThat(statusOf(second)).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    void on_paymentSucceededForCancelledOrder_keepsItCancelledAndPublishesPaymentOrphaned() throws Exception {
        UUID cancelled = cancelledOrder();
        UUID paymentId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();

        send(cancelled, succeeded(eventId, cancelled, paymentId));
        await().atMost(TIMEOUT).until(() -> processedEvents.existsById(eventId));

        assertThat(statusOf(cancelled)).isEqualTo(OrderStatus.CANCELLED);
        List<OutboxEvent> orphaned = orphanedEventsFor(cancelled);
        assertThat(orphaned).hasSize(1);
        JsonNode payload = jsonMapper.readTree(orphaned.get(0).getPayload());
        assertThat(payload.get("paymentId").asString()).isEqualTo(paymentId.toString());
        assertThat(payload.get("amount").decimalValue()).isEqualByComparingTo("39.99");
    }

    @Test
    void on_orderCancelledWhileApplyingPayment_retriesAndPublishesPaymentOrphaned() throws Exception {
        UUID customer = newCustomer();
        UUID orderId = orders.save(new Order(customer)).getId();
        UUID eventId = UUID.randomUUID();
        doAnswer(invocation -> {
                    CompletableFuture.runAsync(() -> orderService.cancel(customer, orderId))
                            .get(10, TimeUnit.SECONDS);
                    return invocation.callRealMethod();
                })
                .doCallRealMethod()
                .when(cache)
                .evictAfterCommit(orderId);

        send(orderId, succeeded(eventId, orderId));
        await().atMost(TIMEOUT).until(() -> processedEvents.existsById(eventId));

        verify(cache, times(2)).evictAfterCommit(orderId);
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.CANCELLED);
        assertThat(orphanedEventsFor(orderId)).hasSize(1);
    }

    @Test
    void on_paymentSucceededForPaidOrder_keepsItPaidWithoutOrphan() throws Exception {
        UUID paid = paidOrder();
        UUID eventId = UUID.randomUUID();

        send(paid, succeeded(eventId, paid));
        await().atMost(TIMEOUT).until(() -> processedEvents.existsById(eventId));

        assertThat(statusOf(paid)).isEqualTo(OrderStatus.PAID);
        assertThat(orphanedEventsFor(paid)).isEmpty();
    }

    @Test
    void on_paymentSucceededForUnknownOrder_isRecordedAndIgnored() throws Exception {
        UUID unknown = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();

        send(unknown, succeeded(eventId, unknown));
        await().atMost(TIMEOUT).until(() -> processedEvents.existsById(eventId));

        assertThat(orders.findById(unknown)).isEmpty();
        assertThat(orphanedEventsFor(unknown)).isEmpty();
    }

    @Test
    void on_unknownType_isRecordedAndIgnored() throws Exception {
        UUID orderId = pendingOrder();
        UUID eventId = UUID.randomUUID();

        send(orderId, """
                {"eventId": "%s", "type": "payment.unknown.v1", "orderId": "%s"}
                """.formatted(eventId, orderId));
        await().atMost(TIMEOUT).until(() -> processedEvents.existsById(eventId));

        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    void on_brokenEvent_goesToDltAndKeepsConsuming() throws Exception {
        UUID orderId = pendingOrder();
        UUID brokenId = UUID.randomUUID();

        send(orderId, withoutOrderId(brokenId));
        send(orderId, succeeded(UUID.randomUUID(), orderId));

        await().atMost(TIMEOUT).until(() -> statusOf(orderId), status -> status == OrderStatus.PAID);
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

    private void send(UUID orderId, String event) throws Exception {
        kafka.send(TOPIC, orderId.toString(), event).get(10, TimeUnit.SECONDS);
    }

    private OrderStatus statusOf(UUID orderId) {
        return orders.findById(orderId).map(Order::getStatus).orElse(null);
    }

    private UUID pendingOrder() {
        return orders.save(new Order(newCustomer())).getId();
    }

    private UUID cancelledOrder() {
        Order order = new Order(newCustomer());
        order.cancel();
        return orders.save(order).getId();
    }

    private UUID paidOrder() {
        Order order = new Order(newCustomer());
        order.markPaid();
        return orders.save(order).getId();
    }

    private List<OutboxEvent> orphanedEventsFor(UUID orderId) {
        return outbox.findAll().stream()
                .filter(event -> event.getAggregateId().equals(orderId))
                .filter(event -> event.getType().equals(PaymentOrphanedEvent.TYPE))
                .toList();
    }

    private UUID newCustomer() {
        return users.save(new User("cliente-" + UUID.randomUUID() + "@x.pt", "hash"))
                .getId();
    }

    private String succeeded(UUID eventId, UUID orderId) {
        return succeeded(eventId, orderId, UUID.randomUUID());
    }

    private String succeeded(UUID eventId, UUID orderId, UUID paymentId) {
        return """
                {"eventId": "%s", "type": "payment.succeeded.v1", "occurredAt": "2026-11-17T10:00:00Z",
                 "paymentId": "%s", "orderId": "%s", "customerId": "%s", "amount": 39.99}
                """.formatted(eventId, paymentId, orderId, UUID.randomUUID());
    }

    private String withoutOrderId(UUID eventId) {
        return """
                {"eventId": "%s", "type": "payment.succeeded.v1", "occurredAt": "2026-11-17T10:00:00Z"}
                """.formatted(eventId);
    }

    private String failed(UUID eventId, UUID orderId) {
        return """
                {"eventId": "%s", "type": "payment.failed.v1", "occurredAt": "2026-11-17T10:00:00Z",
                 "paymentId": "%s", "orderId": "%s", "customerId": "%s", "amount": 39.99}
                """.formatted(eventId, UUID.randomUUID(), orderId, UUID.randomUUID());
    }
}
