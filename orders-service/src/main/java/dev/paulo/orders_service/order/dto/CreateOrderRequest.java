package dev.paulo.orders_service.order.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.List;
import java.util.UUID;

public record CreateOrderRequest(@NotEmpty List<@NotNull @Valid Item> items) {
    public record Item(@NotNull UUID productId, @Positive int quantity) {}
}
