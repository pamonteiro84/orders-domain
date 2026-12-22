package dev.paulo.payments_service.payment.service;

import dev.paulo.payments_service.common.event.EventPublisher;
import dev.paulo.payments_service.order_view.domain.OrderView;
import dev.paulo.payments_service.order_view.domain.OrderViewStatus;
import dev.paulo.payments_service.order_view.repository.OrderViewRepository;
import dev.paulo.payments_service.payment.domain.Payment;
import dev.paulo.payments_service.payment.domain.PaymentStatus;
import dev.paulo.payments_service.payment.dto.PaymentResponse;
import dev.paulo.payments_service.payment.event.PaymentFailedEvent;
import dev.paulo.payments_service.payment.event.PaymentSucceededEvent;
import dev.paulo.payments_service.payment.exception.OrderNotFoundException;
import dev.paulo.payments_service.payment.exception.OrderNotPayableException;
import dev.paulo.payments_service.payment.provider.PaymentProvider;
import dev.paulo.payments_service.payment.repository.PaymentRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentService {

    private final OrderViewRepository orderViews;
    private final PaymentRepository payments;
    private final PaymentProvider provider;
    private final EventPublisher events;

    public PaymentService(
            OrderViewRepository orderViews,
            PaymentRepository payments,
            PaymentProvider provider,
            EventPublisher events) {
        this.orderViews = orderViews;
        this.payments = payments;
        this.provider = provider;
        this.events = events;
    }

    @Transactional
    public PaymentResponse pay(UUID customerId, UUID orderId, String idempotencyKey) {

        OrderView order = orderViews
                .findForUpdateByOrderIdAndCustomerId(orderId, customerId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));

        if (order.getStatus() != OrderViewStatus.PENDING) {
            throw new OrderNotPayableException(orderId, order.getStatus());
        }

        PaymentStatus status = provider.charge(orderId, order.getAmount(), idempotencyKey);

        if (status == PaymentStatus.SUCCEEDED) {
            order.markPaid();
        }

        Payment saved = payments.save(new Payment(orderId, customerId, order.getAmount(), status));

        if (saved.getStatus() == PaymentStatus.SUCCEEDED) {
            events.publish(PaymentSucceededEvent.from(saved));
        } else {
            events.publish(PaymentFailedEvent.from(saved));
        }

        return PaymentResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<PaymentResponse> findByOrder(UUID customerId, UUID orderId) {
        return payments.findByCustomerIdAndOrderIdOrderByCreatedAtAsc(customerId, orderId).stream()
                .map(PaymentResponse::from)
                .toList();
    }
}
