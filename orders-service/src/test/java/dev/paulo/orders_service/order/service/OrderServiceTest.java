package dev.paulo.orders_service.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.paulo.orders_service.common.event.EventPublisher;
import dev.paulo.orders_service.order.cache.OrderCache;
import dev.paulo.orders_service.order.domain.Order;
import dev.paulo.orders_service.order.domain.OrderStatus;
import dev.paulo.orders_service.order.dto.CreateOrderRequest;
import dev.paulo.orders_service.order.dto.OrderResponse;
import dev.paulo.orders_service.order.event.OrderCancelledEvent;
import dev.paulo.orders_service.order.event.OrderCreatedEvent;
import dev.paulo.orders_service.order.exception.InvalidOrderTransitionException;
import dev.paulo.orders_service.order.exception.OrderNotFoundException;
import dev.paulo.orders_service.order.exception.ProductNotFoundException;
import dev.paulo.orders_service.order.repository.OrderRepository;
import dev.paulo.orders_service.product.domain.Product;
import dev.paulo.orders_service.product.repository.ProductRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    OrderRepository orders;

    @Mock
    ProductRepository products;

    @Mock
    EventPublisher events;

    @Mock
    OrderCache cache;

    @InjectMocks
    OrderService service;

    @Test
    void create_usesPriceFromDatabase() {
        UUID productId = UUID.randomUUID();
        Product product = mock(Product.class);
        when(product.getId()).thenReturn(productId);
        when(product.getPrice()).thenReturn(new BigDecimal("39.99"));
        when(products.findAllById(anyCollection())).thenReturn(List.of(product));
        when(orders.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        var request = new CreateOrderRequest(List.of(new CreateOrderRequest.Item(productId, 2)));

        UUID customer = UUID.randomUUID();
        OrderResponse response = service.create(customer, request);

        assertThat(response.totalAmount()).isEqualByComparingTo("79.98");
        assertThat(response.items().get(0).unitPrice()).isEqualByComparingTo("39.99");

        ArgumentCaptor<OrderCreatedEvent> captor = ArgumentCaptor.forClass(OrderCreatedEvent.class);
        verify(events).publish(captor.capture());
        OrderCreatedEvent event = captor.getValue();
        assertThat(event.type()).isEqualTo(OrderCreatedEvent.TYPE);
        assertThat(event.orderId()).isEqualTo(response.id());
        assertThat(event.customerId()).isEqualTo(customer);
        assertThat(event.amount()).isEqualByComparingTo("79.98");
    }

    @Test
    void create_withUnknownProduct_throwsAndDoesNotSave() {
        UUID unknown = UUID.randomUUID();
        when(products.findAllById(anyCollection())).thenReturn(List.of());

        var request = new CreateOrderRequest(List.of(new CreateOrderRequest.Item(unknown, 1)));

        assertThatThrownBy(() -> service.create(UUID.randomUUID(), request))
                .isInstanceOf(ProductNotFoundException.class);
        verify(orders, never()).save(any());
        verify(events, never()).publish(any());
    }

    @Test
    void get_cacheMiss_readsDatabaseAndCachesOrder() {
        UUID customer = UUID.randomUUID();
        Order order = new Order(customer);
        order.addItem(UUID.randomUUID(), "adagio", 2, new BigDecimal("39.99"));
        when(orders.findWithItemsByIdAndCustomerId(order.getId(), customer)).thenReturn(Optional.of(order));

        OrderResponse response = service.get(customer, order.getId());

        assertThat(response.id()).isEqualTo(order.getId());
        assertThat(response.items()).hasSize(1);
        assertThat(response.totalAmount()).isEqualByComparingTo("79.98");
        verify(cache).put(response);
    }

    @Test
    void get_cacheHit_returnsCachedOrderWithoutQueryingDatabase() {
        UUID customer = UUID.randomUUID();
        OrderResponse cached = OrderResponse.from(new Order(customer));
        when(cache.get(cached.id())).thenReturn(Optional.of(cached));

        OrderResponse response = service.get(customer, cached.id());

        assertThat(response).isEqualTo(cached);
        verify(orders, never()).findWithItemsByIdAndCustomerId(any(), any());
    }

    @Test
    void get_cachedOrderOfAnotherCustomer_readsDatabaseAndThrowsNotFound() {
        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        OrderResponse cached = OrderResponse.from(new Order(owner));
        when(cache.get(cached.id())).thenReturn(Optional.of(cached));
        when(orders.findWithItemsByIdAndCustomerId(cached.id(), other)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(other, cached.id())).isInstanceOf(OrderNotFoundException.class);
        verify(cache, never()).put(any());
    }

    @Test
    void get_withUnknownId_throwsOrderNotFound() {
        UUID customer = UUID.randomUUID();
        UUID unknown = UUID.randomUUID();
        when(orders.findWithItemsByIdAndCustomerId(unknown, customer)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(customer, unknown)).isInstanceOf(OrderNotFoundException.class);
        verify(cache, never()).put(any());
    }

    @Test
    void cancel_ofOtherCustomersOrder_throwsOrderNotFound() {
        UUID customer = UUID.randomUUID();
        UUID orderOfAnother = UUID.randomUUID();
        when(orders.findWithItemsByIdAndCustomerId(orderOfAnother, customer)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancel(customer, orderOfAnother)).isInstanceOf(OrderNotFoundException.class);
        verify(events, never()).publish(any());
    }

    @Test
    void cancel_pendingOrder_publishesOrderCancelledEvent() {
        UUID customer = UUID.randomUUID();
        Order order = new Order(customer);
        order.addItem(UUID.randomUUID(), "adagio", 1, new BigDecimal("39.99"));
        when(orders.findWithItemsByIdAndCustomerId(order.getId(), customer)).thenReturn(Optional.of(order));

        OrderResponse response = service.cancel(customer, order.getId());

        assertThat(response.status()).isEqualTo(OrderStatus.CANCELLED);

        ArgumentCaptor<OrderCancelledEvent> captor = ArgumentCaptor.forClass(OrderCancelledEvent.class);
        verify(events).publish(captor.capture());
        OrderCancelledEvent event = captor.getValue();
        assertThat(event.type()).isEqualTo(OrderCancelledEvent.TYPE);
        assertThat(event.orderId()).isEqualTo(order.getId());
        assertThat(event.aggregateId()).isEqualTo(order.getId());
        assertThat(event.customerId()).isEqualTo(customer);
        assertThat(event.occurredAt()).isEqualTo(order.getUpdatedAt());
    }

    @Test
    void cancel_alreadyCancelled_throwsAndPublishesNothing() {
        UUID customer = UUID.randomUUID();
        Order order = new Order(customer);
        order.addItem(UUID.randomUUID(), "adagio", 1, new BigDecimal("39.99"));
        order.cancel();
        Instant cancelledAt = order.getUpdatedAt();
        when(orders.findWithItemsByIdAndCustomerId(order.getId(), customer)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.cancel(customer, order.getId()))
                .isInstanceOf(InvalidOrderTransitionException.class);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.getUpdatedAt()).isEqualTo(cancelledAt);
        verify(events, never()).publish(any());
    }

    @Test
    void list_capsPageSizeAt100AndSortsByNewest() {
        UUID customer = UUID.randomUUID();
        when(orders.findByCustomerId(eq(customer), any(Pageable.class))).thenReturn(Page.empty());

        service.list(customer, 0, 500);

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(orders).findByCustomerId(eq(customer), captor.capture());
        assertThat(captor.getValue().getPageSize()).isEqualTo(100);
        assertThat(captor.getValue().getSort().getOrderFor("createdAt").isDescending())
                .isTrue();
    }

    @Test
    void list_withNegativePageOrZeroSize_usesSafeDefaults() {
        UUID customer = UUID.randomUUID();
        when(orders.findByCustomerId(eq(customer), any(Pageable.class))).thenReturn(Page.empty());

        service.list(customer, -3, 0);

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(orders).findByCustomerId(eq(customer), captor.capture());
        assertThat(captor.getValue().getPageNumber()).isZero();
        assertThat(captor.getValue().getPageSize()).isEqualTo(1);
    }
}
