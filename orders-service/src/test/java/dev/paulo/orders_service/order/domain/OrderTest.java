package dev.paulo.orders_service.order.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.paulo.orders_service.order.exception.InvalidOrderTransitionException;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OrderTest {

    @Test
    void newOrder_isPendingWithZeroTotal() {
        Order order = new Order(UUID.randomUUID());

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getTotalAmount()).isEqualByComparingTo("0");
        assertThat(order.getItems()).isEmpty();
    }

    @Test
    void addItem_addsToItemsAndUpdatesTotal() {
        Order order = new Order(UUID.randomUUID());

        order.addItem(UUID.randomUUID(), "adagio", 2, new BigDecimal("39.99"));
        order.addItem(UUID.randomUUID(), "frappe", 1, new BigDecimal("39.90"));

        assertThat(order.getItems()).hasSize(2);
        assertThat(order.getTotalAmount()).isEqualByComparingTo("119.88");
    }

    @Test
    void cancel_pendingOrder_becomesCancelled() {
        Order order = new Order(UUID.randomUUID());

        order.cancel();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    void cancel_alreadyCancelled_throws() {
        Order order = new Order(UUID.randomUUID());
        order.cancel();

        assertThatThrownBy(() -> order.cancel()).isInstanceOf(InvalidOrderTransitionException.class);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    void cancel_paidOrder_throwsAndStaysPaid() {
        Order order = new Order(UUID.randomUUID());
        order.markPaid();

        assertThatThrownBy(order::cancel)
                .isInstanceOf(InvalidOrderTransitionException.class)
                .hasMessageContaining("from PAID to CANCELLED");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void markPaid_pendingOrder_becomesPaid() {
        Order order = new Order(UUID.randomUUID());

        order.markPaid();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void markPaid_cancelledOrder_throwsAndStaysCancelled() {
        Order order = new Order(UUID.randomUUID());
        order.cancel();

        assertThatThrownBy(order::markPaid)
                .isInstanceOf(InvalidOrderTransitionException.class)
                .hasMessageContaining("from CANCELLED to PAID");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
    }
}
