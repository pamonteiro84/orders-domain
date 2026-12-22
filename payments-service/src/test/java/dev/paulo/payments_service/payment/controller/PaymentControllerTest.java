package dev.paulo.payments_service.payment.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.paulo.payments_service.TestcontainersConfiguration;
import dev.paulo.payments_service.inbox.repository.ProcessedEventRepository;
import dev.paulo.payments_service.order_view.domain.OrderView;
import dev.paulo.payments_service.order_view.domain.OrderViewStatus;
import dev.paulo.payments_service.order_view.repository.OrderViewRepository;
import dev.paulo.payments_service.outbox.domain.OutboxEvent;
import dev.paulo.payments_service.outbox.repository.OutboxEventRepository;
import dev.paulo.payments_service.payment.domain.PaymentStatus;
import dev.paulo.payments_service.payment.event.PaymentFailedEvent;
import dev.paulo.payments_service.payment.provider.PaymentProvider;
import dev.paulo.payments_service.payment.repository.PaymentRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PaymentControllerTest {

    private static final BigDecimal AMOUNT = new BigDecimal("39.99");
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OrderViewRepository orderViews;

    @Autowired
    private PaymentRepository payments;

    @Autowired
    private ProcessedEventRepository processedEvents;

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OutboxEventRepository outbox;

    @MockitoSpyBean
    private StringRedisTemplate redis;

    @MockitoSpyBean
    private PaymentProvider provider;

    private final UUID customer = UUID.randomUUID();

    @Test
    void pay_pendingOrder_returns201WithAmountFromOrderView() throws Exception {
        UUID order = pendingOrder(customer);

        pay(customer, "k1", order)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", startsWith("/payments/")))
                .andExpect(jsonPath("$.orderId").value(order.toString()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.amount").value(39.99));

        assertThat(paymentsOf(order)).isEqualTo(1);
    }

    @Test
    void pay_succeeded_marksOrderPaidAndRejectsAnotherKeyWithoutCharging() throws Exception {
        UUID order = pendingOrder(customer);

        pay(customer, "k1", order).andExpect(status().isCreated());

        assertThat(orderViews.findById(order).orElseThrow().getStatus()).isEqualTo(OrderViewStatus.PAID);

        pay(customer, "k2", order)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Order cannot be paid"));

        assertThat(paymentsOf(order)).isEqualTo(1);
        verify(provider, times(1)).charge(eq(order), any(), any());
    }

    @Test
    void pay_cancelledOrder_returns409WithoutChargingAndFreesKey() throws Exception {
        UUID order = UUID.randomUUID();
        orderViews.save(new OrderView(order, customer, AMOUNT, OrderViewStatus.CANCELLED));

        pay(customer, "k1", order)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Order cannot be paid"));

        assertThat(paymentsOf(order)).isZero();
        verify(provider, never()).charge(eq(order), any(), any());
        assertThat(redis.hasKey(redisKey(customer, "k1"))).isFalse();
    }

    @Test
    void pay_providerDeclines_returns201FailedPublishesFailedAndAllowsRetry() throws Exception {
        UUID order = pendingOrder(customer);
        doReturn(PaymentStatus.FAILED).doCallRealMethod().when(provider).charge(eq(order), any(), any());

        pay(customer, "k1", order)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FAILED"));

        assertThat(orderViews.findById(order).orElseThrow().getStatus()).isEqualTo(OrderViewStatus.PENDING);
        assertThat(outbox.findAll().stream()
                        .filter(event -> event.getAggregateId().equals(order))
                        .map(OutboxEvent::getType))
                .containsExactly(PaymentFailedEvent.TYPE);

        pay(customer, "k2", order)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));

        assertThat(paymentsOf(order)).isEqualTo(2);
    }

    @Test
    void pay_withoutIdempotencyKey_returns400() throws Exception {
        UUID order = pendingOrder(customer);

        mockMvc.perform(request(customer, order)).andExpect(status().isBadRequest());

        assertThat(paymentsOf(order)).isZero();
    }

    @Test
    void pay_orderOfAnotherCustomer_returns404AndFreesKey() throws Exception {
        UUID order = pendingOrder(UUID.randomUUID());

        pay(customer, "k1", order)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Order not found"));

        assertThat(paymentsOf(order)).isZero();
        assertThat(redis.hasKey(redisKey(customer, "k1"))).isFalse();
    }

    @Test
    void pay_reusedKey_returnsOriginalForSameOrderAnd422ForAnother() throws Exception {
        UUID order = pendingOrder(customer);
        String first = pay(customer, "k1", order)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String repeated = pay(customer, "k1", order)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        UUID otherOrder = pendingOrder(customer);
        pay(customer, "k1", otherOrder)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.title").value("Idempotency key already used"));

        UUID otherCustomer = UUID.randomUUID();
        pay(otherCustomer, "k1", pendingOrder(otherCustomer)).andExpect(status().isCreated());

        assertThat(repeated).isEqualTo(first);
        assertThat(paymentsOf(order)).isEqualTo(1);
        assertThat(paymentsOf(otherOrder)).isZero();
        verify(provider, times(1)).charge(eq(order), any(), eq("k1"));
    }

    @Test
    void pay_sameKeyWhileFirstIsCharging_returns409WithoutSecondCharge() throws Exception {
        UUID order = pendingOrder(customer);
        CountDownLatch charging = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        doAnswer(invocation -> {
                    charging.countDown();
                    finish.await(5, TimeUnit.SECONDS);
                    return invocation.callRealMethod();
                })
                .when(provider)
                .charge(eq(order), any(), any());

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<Integer> first = executor.submit(() -> statusOf(customer, "k1", order));
            assertThat(charging.await(5, TimeUnit.SECONDS)).isTrue();

            pay(customer, "k1", order)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.title").value("Payment in progress or already made"));

            finish.countDown();
            assertThat(first.get()).isEqualTo(201);
        }

        assertThat(paymentsOf(order)).isEqualTo(1);
        verify(provider, times(1)).charge(eq(order), any(), any());
    }

    @Test
    void pay_concurrentRequestsWithRedisDown_keepOnePayment() throws Exception {
        doThrow(new QueryTimeoutException("redis down")).when(redis).opsForValue();
        UUID order = pendingOrder(customer);
        List<Callable<Integer>> requests = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            requests.add(() -> statusOf(customer, "k1", order));
        }

        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            for (Future<Integer> result : executor.invokeAll(requests)) {
                statuses.add(result.get());
            }
        }

        assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        assertThat(paymentsOf(order)).isEqualTo(1);
        verify(provider, times(1)).charge(eq(order), any(), any());
    }

    @Test
    void pay_concurrentRequestsWithDifferentKeys_chargesOnce() throws Exception {
        UUID order = pendingOrder(customer);
        CountDownLatch charges = new CountDownLatch(2);
        CountDownLatch finish = new CountDownLatch(1);
        doAnswer(invocation -> {
                    charges.countDown();
                    finish.await(5, TimeUnit.SECONDS);
                    return invocation.callRealMethod();
                })
                .when(provider)
                .charge(eq(order), any(), any());

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Integer> first = executor.submit(() -> statusOf(customer, "k1", order));
            Future<Integer> second = executor.submit(() -> statusOf(customer, "k2", order));

            assertThat(charges.await(2, TimeUnit.SECONDS)).isFalse();
            finish.countDown();

            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(201, 409);
        }

        assertThat(paymentsOf(order)).isEqualTo(1);
        verify(provider, times(1)).charge(eq(order), any(), any());
    }

    @Test
    void pay_orderCancelledWhileCharging_staysPaidAndIgnoresCancel() throws Exception {
        UUID order = pendingOrder(customer);
        UUID cancelledEventId = UUID.randomUUID();
        CountDownLatch charging = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        doAnswer(invocation -> {
                    charging.countDown();
                    finish.await(10, TimeUnit.SECONDS);
                    return invocation.callRealMethod();
                })
                .when(provider)
                .charge(eq(order), any(), any());

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<Integer> payment = executor.submit(() -> statusOf(customer, "k1", order));
            assertThat(charging.await(5, TimeUnit.SECONDS)).isTrue();

            kafka.send("orders", order.toString(), cancelled(cancelledEventId, order))
                    .get(10, TimeUnit.SECONDS);
            await().atMost(TIMEOUT).until(this::someoneWaitsForRowLock);

            finish.countDown();
            assertThat(payment.get()).isEqualTo(201);
        }

        await().atMost(TIMEOUT).until(() -> processedEvents.existsById(cancelledEventId));
        assertThat(orderViews.findById(order).orElseThrow().getStatus()).isEqualTo(OrderViewStatus.PAID);
        assertThat(paymentsOf(order)).isEqualTo(1);
    }

    @Test
    void list_failedThenSucceeded_returnsBothInOrder() throws Exception {
        UUID order = pendingOrder(customer);
        doReturn(PaymentStatus.FAILED).doCallRealMethod().when(provider).charge(eq(order), any(), any());
        pay(customer, "k1", order).andExpect(status().isCreated());
        pay(customer, "k2", order).andExpect(status().isCreated());

        list(customer, order)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].orderId").value(order.toString()))
                .andExpect(jsonPath("$[0].status").value("FAILED"))
                .andExpect(jsonPath("$[1].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$[1].amount").value(39.99));
    }

    @Test
    void list_orderOfAnotherCustomer_returnsEmpty() throws Exception {
        UUID order = pendingOrder(customer);
        pay(customer, "k1", order).andExpect(status().isCreated());

        list(UUID.randomUUID(), order)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void list_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/payments").param("orderId", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void list_invalidOrderId_returns400() throws Exception {
        mockMvc.perform(get("/payments").param("orderId", "abc").with(as(customer)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void list_missingOrderId_returns400() throws Exception {
        mockMvc.perform(get("/payments").with(as(customer)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    private boolean someoneWaitsForRowLock() {
        Integer waiting = jdbc.queryForObject("select count(*) from pg_locks where not granted", Integer.class);
        return waiting != null && waiting > 0;
    }

    private String cancelled(UUID eventId, UUID orderId) {
        return """
                {"eventId": "%s", "type": "order.cancelled.v1", "occurredAt": "2026-11-23T10:00:00Z",
                 "orderId": "%s", "customerId": "%s"}
                """.formatted(eventId, orderId, customer);
    }

    private ResultActions pay(UUID customerId, String key, UUID orderId) throws Exception {
        return mockMvc.perform(request(customerId, orderId).header("Idempotency-Key", key));
    }

    private ResultActions list(UUID customerId, UUID orderId) throws Exception {
        return mockMvc.perform(
                get("/payments").param("orderId", orderId.toString()).with(as(customerId)));
    }

    private int statusOf(UUID customerId, String key, UUID orderId) throws Exception {
        return pay(customerId, key, orderId).andReturn().getResponse().getStatus();
    }

    private MockHttpServletRequestBuilder request(UUID customerId, UUID orderId) {
        return post("/payments")
                .with(as(customerId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        { "orderId": "%s" }
                        """.formatted(orderId));
    }

    private RequestPostProcessor as(UUID customerId) {
        return jwt().jwt(token -> token.subject(customerId.toString()));
    }

    private UUID pendingOrder(UUID customerId) {
        UUID orderId = UUID.randomUUID();
        orderViews.save(new OrderView(orderId, customerId, AMOUNT, OrderViewStatus.PENDING));
        return orderId;
    }

    private long paymentsOf(UUID orderId) {
        return payments.findAll().stream()
                .filter(payment -> payment.getOrderId().equals(orderId))
                .count();
    }

    private String redisKey(UUID customerId, String key) {
        return "idem:" + customerId + ":" + key;
    }
}
