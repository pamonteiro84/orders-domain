package dev.paulo.payments_service.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

import dev.paulo.payments_service.TestcontainersConfiguration;
import dev.paulo.payments_service.outbox.domain.OutboxEvent;
import dev.paulo.payments_service.outbox.repository.OutboxEventRepository;
import dev.paulo.payments_service.payment.event.PaymentSucceededEvent;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class OutboxRelayTest {

    private static final String TOPIC = "payments";
    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    @Autowired
    private OutboxEventRepository outbox;

    @MockitoSpyBean
    private KafkaTemplate<?, ?> kafka;

    @Test
    void publishPending_kafkaDown_keepsEventPendingAndSendsItLater() {
        doReturn(CompletableFuture.failedFuture(new KafkaException("kafka down")))
                .when(kafka())
                .send(eq(TOPIC), anyString(), anyString());
        UUID orderId = UUID.randomUUID();
        UUID eventId = outbox.save(new OutboxEvent(orderId, PaymentSucceededEvent.TYPE, "{}"))
                .getId();

        await().atMost(TIMEOUT).untilAsserted(() -> verify(kafka(), atLeast(2)).send(TOPIC, orderId.toString(), "{}"));
        assertThat(outbox.findById(eventId).orElseThrow().getPublishedAt()).isEmpty();

        reset(kafka);

        await().atMost(TIMEOUT)
                .until(() ->
                        outbox.findById(eventId).orElseThrow().getPublishedAt().isPresent());
    }

    @SuppressWarnings("unchecked")
    private KafkaTemplate<String, String> kafka() {
        return (KafkaTemplate<String, String>) kafka;
    }
}
