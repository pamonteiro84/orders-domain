package dev.paulo.orders_service.order.cache;

import dev.paulo.orders_service.order.dto.OrderResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Component
public class OrderCache {

    private static final Logger LOG = LoggerFactory.getLogger(OrderCache.class);
    private static final Duration TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    private OrderCache(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    public Optional<OrderResponse> get(UUID orderId) {
        try {
            String value = redis.opsForValue().get(key(orderId));
            return Optional.ofNullable(value).map(cached -> json.readValue(cached, OrderResponse.class));
        } catch (DataAccessException ex) {
            LOG.warn("Redis unavailable, reading order {} from the database", orderId, ex);
            return Optional.empty();
        } catch (JacksonException ex) {
            LOG.warn("Unreadable cache entry for order {}, reading from the database", orderId, ex);
            return Optional.empty();
        }
    }

    public void put(OrderResponse order) {
        try {
            redis.opsForValue().set(key(order.id()), json.writeValueAsString(order), TTL);
        } catch (DataAccessException ex) {
            LOG.warn("Could not cache order {}", order.id(), ex);
        }
    }

    public void evict(UUID orderId) {
        try {
            redis.delete(key(orderId));
        } catch (DataAccessException ex) {
            LOG.warn("Could not evict order {}", orderId, ex);
        }
    }

    public void evictAfterCommit(UUID orderId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                evict(orderId);
            }
        });
    }

    private String key(UUID orderId) {
        return "order:" + orderId;
    }
}
