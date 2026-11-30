package dev.paulo.payments_service.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PaymentTest {

    @Test
    void markRefundNeeded_succeededPayment_becomesRefundNeededAndUpdatesTime() {
        Payment payment = paymentIn(PaymentStatus.SUCCEEDED);

        payment.markRefundNeeded();

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUND_NEEDED);
        assertThat(payment.getUpdatedAt()).isAfterOrEqualTo(payment.getCreatedAt());
    }

    @Test
    void markRefundNeeded_failedPayment_throwsAndStaysFailed() {
        Payment payment = paymentIn(PaymentStatus.FAILED);

        assertThatThrownBy(payment::markRefundNeeded)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FAILED");
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(payment.getUpdatedAt()).isEqualTo(payment.getCreatedAt());
    }

    private Payment paymentIn(PaymentStatus status) {
        return new Payment(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("39.99"), status);
    }
}
