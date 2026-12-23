package com.innowise.orderservice.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.innowise.orderservice.dto.request.CreateOrderRequest;
import com.innowise.orderservice.dto.request.OrderItemRequest;
import com.innowise.orderservice.dto.response.UserDto;
import com.innowise.orderservice.entity.Order;
import com.innowise.orderservice.security.TestJwt;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UserIntegrationTest extends AbstractIntegrationTest {

    private static final long USER_ID = 10L;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TimeLimiterRegistry timeLimiterRegistry;

    private void getOrderAsOwner(Long orderId, boolean expectedUserInfo) throws Exception {
        mockMvc.perform(get("/api/orders/{id}", orderId).with(TestJwt.user(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(orderId))
                .andExpect(jsonPath("$.userInfoAvailable").value(expectedUserInfo));
    }

    @Test
    void cacheMiss_shouldCallUserServiceOnceAndStoreTheUserInRedis() throws Exception {
        stubUser(USER_ID);
        Order order = saveOrder(USER_ID);

        mockMvc.perform(get("/api/orders/{id}", order.getId()).with(TestJwt.user(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userInfoAvailable").value(true))
                .andExpect(jsonPath("$.user.id").value(USER_ID))
                .andExpect(jsonPath("$.user.name").value("John"))
                .andExpect(jsonPath("$.user.email").value("user10@example.com"));

        verifyUserLookups(USER_ID, 1);
        assertEquals(userDto(USER_ID), usersCache().get(USER_ID, UserDto.class));
    }

    @Test
    void cacheHit_shouldNotCallUserServiceAgain() throws Exception {
        stubUser(USER_ID);
        Order order = saveOrder(USER_ID);

        getOrderAsOwner(order.getId(), true);
        getOrderAsOwner(order.getId(), true);
        getOrderAsOwner(order.getId(), true);

        verifyUserLookups(USER_ID, 1);
    }

    @Test
    void cacheHit_shouldBeSharedBetweenEndpoints() throws Exception {
        stubUser(USER_ID);
        Order order = saveOrder(USER_ID);

        getOrderAsOwner(order.getId(), true);

        mockMvc.perform(get("/api/orders").with(TestJwt.user(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].userInfoAvailable").value(true))
                .andExpect(jsonPath("$.content[0].user.name").value("John"));

        mockMvc.perform(get("/api/orders/user/{userId}", USER_ID).with(TestJwt.admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].user.name").value("John"));

        verifyUserLookups(USER_ID, 1);
    }

    @Test
    void cacheHit_shouldKeepServingTheUserWhileUserServiceIsDown() throws Exception {
        stubUser(USER_ID);
        Order order = saveOrder(USER_ID);
        getOrderAsOwner(order.getId(), true);

        stubUserStatus(USER_ID, 500);

        getOrderAsOwner(order.getId(), true);

        verifyUserLookups(USER_ID, 1);
    }

    @Test
    void list_shouldAskUserServiceOncePerUser() throws Exception {
        stubUser(USER_ID);
        saveOrder(USER_ID);
        saveOrder(USER_ID);
        saveOrder(USER_ID);

        mockMvc.perform(get("/api/orders").with(TestJwt.user(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(3))
                .andExpect(jsonPath("$.content[2].user.name").value("John"));

        verifyUserLookups(USER_ID, 1);
    }

    @Test
    void notFound_shouldNotBeCached() throws Exception {
        stubUserStatus(USER_ID, 404);
        Order order = saveOrder(USER_ID);

        getOrderAsOwner(order.getId(), false);
        getOrderAsOwner(order.getId(), false);

        verifyUserLookups(USER_ID, 2);
        assertNull(usersCache().get(USER_ID));
    }

    @Test
    void circuitBreaker_shouldBeConfiguredFromApplicationYaml() {
        CircuitBreakerConfig config = userServiceBreaker()
                .orElseThrow(() -> new AssertionError("the userService circuit breaker is not configured"))
                .getCircuitBreakerConfig();

        assertEquals(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED, config.getSlidingWindowType());
        assertEquals(5, config.getSlidingWindowSize());
        assertEquals(5, config.getMinimumNumberOfCalls());
        assertEquals(50f, config.getFailureRateThreshold());
        assertEquals(2, config.getPermittedNumberOfCallsInHalfOpenState());

        Duration timeout = timeLimiterRegistry.find("userService")
                .orElseThrow(() -> new AssertionError("the userService time limiter is not configured"))
                .getTimeLimiterConfig()
                .getTimeoutDuration();
        assertEquals(Duration.ofSeconds(5), timeout);
    }

    @Test
    void serverErrors_shouldFallBackGracefullyAndThenOpenTheCircuit() throws Exception {
        stubUserStatus(USER_ID, 500);
        Order order = saveOrder(USER_ID);

        for (int call = 1; call <= 5; call++) {
            getOrderAsOwner(order.getId(), false);
        }
        verifyUserLookups(USER_ID, 5);

        CircuitBreaker breaker = userServiceBreaker()
                .orElseThrow(() -> new AssertionError("the userService circuit breaker was never created"));
        assertEquals(CircuitBreaker.State.OPEN, breaker.getState());

        getOrderAsOwner(order.getId(), false);
        getOrderAsOwner(order.getId(), false);
        verifyUserLookups(USER_ID, 5);
    }

    @Test
    void fallback_shouldNotBeCached_andTheUserIsServedAgainAfterRecovery() throws Exception {
        stubUserStatus(USER_ID, 500);
        Order order = saveOrder(USER_ID);

        getOrderAsOwner(order.getId(), false);
        assertNull(usersCache().get(USER_ID));

        // User Service recovers and the circuit closes again
        userServiceBreaker().ifPresent(CircuitBreaker::reset);
        stubUser(USER_ID);

        getOrderAsOwner(order.getId(), true);
        assertEquals(userDto(USER_ID), usersCache().get(USER_ID, UserDto.class));
    }

    @Test
    void create_shouldReturnServiceUnavailableWhenUserServiceFails() throws Exception {
        stubUserStatus(USER_ID, 500);
        saveItem("Laptop", "50.00");

        CreateOrderRequest request = new CreateOrderRequest(
                List.of(new OrderItemRequest(1L, 1)));

        mockMvc.perform(post("/api/orders")
                        .with(TestJwt.user(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503));

        assertEquals(0L, jdbcTemplate.queryForObject("select count(*) from orders", Long.class));
    }
}
