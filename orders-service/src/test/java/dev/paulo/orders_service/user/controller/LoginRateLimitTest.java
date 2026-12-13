package dev.paulo.orders_service.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.paulo.orders_service.TestcontainersConfiguration;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class LoginRateLimitTest {

    private static final int MAX_ATTEMPTS = 5;
    private static final String PASSWORD = "segredo123";
    private static final String WRONG_PASSWORD = "errada";

    @Autowired
    private MockMvc mockMvc;

    @MockitoSpyBean
    private StringRedisTemplate redis;

    @Test
    void login_sixthAttemptWithCorrectPassword_returns429WithRetryAfter() throws Exception {
        String ip = randomIp();
        String email = registeredEmail();
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            login(ip, email, WRONG_PASSWORD).andExpect(status().isUnauthorized());
        }

        String retryAfter = login(ip, email, PASSWORD)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.title").value("Too many login attempts"))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andReturn()
                .getResponse()
                .getHeader(HttpHeaders.RETRY_AFTER);

        assertThat(Long.parseLong(retryAfter)).isBetween(1L, 60L);
    }

    @Test
    void login_sixthAttemptAfterFiveSuccesses_returns429() throws Exception {
        String ip = randomIp();
        String email = registeredEmail();
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            login(ip, email, PASSWORD).andExpect(status().isOk());
        }

        login(ip, email, PASSWORD).andExpect(status().isTooManyRequests());
    }

    @Test
    void login_sameEmailInMixedCaseFromDifferentIps_returns429() throws Exception {
        String email = randomEmail();
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            String typed = attempt % 2 == 0 ? email.toUpperCase() : email;
            login(randomIp(), typed, WRONG_PASSWORD).andExpect(status().isUnauthorized());
        }

        login(randomIp(), email.toUpperCase(), WRONG_PASSWORD).andExpect(status().isTooManyRequests());
    }

    @Test
    void login_sameIpWithDifferentEmails_returns429() throws Exception {
        String ip = randomIp();
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            login(ip, randomEmail(), WRONG_PASSWORD).andExpect(status().isUnauthorized());
        }

        login(ip, randomEmail(), WRONG_PASSWORD).andExpect(status().isTooManyRequests());
    }

    @Test
    void login_fromBlockedIp_doesNotCountForEmail() throws Exception {
        String blockedIp = randomIp();
        String email = registeredEmail();
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            login(blockedIp, randomEmail(), WRONG_PASSWORD).andExpect(status().isUnauthorized());
        }
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            login(blockedIp, email, WRONG_PASSWORD).andExpect(status().isTooManyRequests());
        }

        login(randomIp(), email, PASSWORD).andExpect(status().isOk());
    }

    @Test
    void login_withBlockedCounterWithoutTtl_returns429AndSetsTtl() throws Exception {
        String ip = randomIp();
        String key = "login:ip:" + ip;
        redis.opsForValue().set(key, "9");
        assertThat(redis.getExpire(key)).isEqualTo(-1);

        login(ip, randomEmail(), WRONG_PASSWORD).andExpect(status().isTooManyRequests());

        assertThat(redis.getExpire(key)).isBetween(1L, 60L);
    }

    @Test
    void login_afterWindowExpires_returns200() throws Exception {
        String ip = randomIp();
        String email = registeredEmail();
        String key = "login:ip:" + ip;
        redis.opsForValue().set(key, "5", Duration.ofSeconds(2));

        String retryAfter = login(ip, email, PASSWORD)
                .andExpect(status().isTooManyRequests())
                .andReturn()
                .getResponse()
                .getHeader(HttpHeaders.RETRY_AFTER);
        assertThat(Long.parseLong(retryAfter)).isBetween(1L, 2L);

        await().atMost(Duration.ofSeconds(5)).until(() -> !redis.hasKey(key));

        login(ip, email, PASSWORD).andExpect(status().isOk());
        assertThat(redis.opsForValue().get(key)).isEqualTo("1");
    }

    @Test
    void login_whenKeyExpiresBeforeTtlIsRead_returnsRetryAfterOfOneSecond() throws Exception {
        String ip = randomIp();
        String key = "login:ip:" + ip;
        redis.opsForValue().set(key, "5", Duration.ofMinutes(1));
        doReturn(-2L).when(redis).getExpire(key);

        login(ip, randomEmail(), WRONG_PASSWORD)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "1"));
    }

    @Test
    void login_concurrentAttempts_allowsOnlyFive() throws Exception {
        String ip = randomIp();
        String email = randomEmail();
        Callable<Integer> attempt =
                () -> login(ip, email, WRONG_PASSWORD).andReturn().getResponse().getStatus();

        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(10)) {
            for (Future<Integer> result : executor.invokeAll(Collections.nCopies(10, attempt))) {
                statuses.add(result.get());
            }
        }

        assertThat(statuses).containsExactlyInAnyOrder(401, 401, 401, 401, 401, 429, 429, 429, 429, 429);
    }

    @Test
    void login_withRedisDown_returns200() throws Exception {
        String email = registeredEmail();
        doThrow(new QueryTimeoutException("redis down")).when(redis).opsForValue();

        login(randomIp(), email, PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());

        verify(redis).opsForValue();
    }

    private String randomIp() {
        return UUID.randomUUID().toString();
    }

    private String randomEmail() {
        return "ana-" + UUID.randomUUID() + "@x.pt";
    }

    private String registeredEmail() throws Exception {
        String email = randomEmail();
        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(email, PASSWORD)))
                .andExpect(status().isCreated());
        return email;
    }

    private ResultActions login(String ip, String email, String password) throws Exception {
        return mockMvc.perform(post("/auth/login")
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                })
                .contentType(MediaType.APPLICATION_JSON)
                .content(credentials(email, password)));
    }

    private String credentials(String email, String password) {
        return """
                { "email": "%s", "password": "%s" }
                """.formatted(email, password);
    }
}
