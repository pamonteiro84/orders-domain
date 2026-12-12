package dev.paulo.orders_service.user.ratelimit;

import dev.paulo.orders_service.user.domain.User;
import dev.paulo.orders_service.user.exception.TooManyLoginAttemptsException;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
public class LoginRateLimiter {

    private static final Logger LOG = LoggerFactory.getLogger(LoginRateLimiter.class);
    private static final int MAX_ATTEMPTS = 5;
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final long NO_TTL = -1;

    private final StringRedisTemplate redis;

    public LoginRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void check(String ip, String email) {
        try {
            count("login:ip:" + ip);
            count("login:email:" + User.normalizeEmail(email));
        } catch (DataAccessException ex) {
            LOG.warn("Redis unavailable, login attempt not rate limited", ex);
        }
    }

    private void count(String key) {
        long attempts = redis.opsForValue().increment(key);
        long secondsLeft = redis.getExpire(key);

        if (secondsLeft == NO_TTL) {
            redis.expire(key, WINDOW);
            secondsLeft = WINDOW.toSeconds();
        }

        if (attempts > MAX_ATTEMPTS) {
            throw new TooManyLoginAttemptsException(Duration.ofSeconds((Math.max(secondsLeft, 1))));
        }
    }
}
