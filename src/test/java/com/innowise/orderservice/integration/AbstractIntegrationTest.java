package com.innowise.orderservice.integration;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.innowise.orderservice.config.CacheConfig;
import com.innowise.orderservice.dto.response.UserDto;
import com.innowise.orderservice.entity.Item;
import com.innowise.orderservice.entity.Order;
import com.innowise.orderservice.entity.OrderStatus;
import com.innowise.orderservice.repository.ItemRepository;
import com.innowise.orderservice.repository.OrderRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.util.Objects;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

@SpringBootTest
@AutoConfigureMockMvc
public abstract class AbstractIntegrationTest {

    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("orders_it")
            .withUsername("test")
            .withPassword("test");

    protected static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379)
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n", 1));

    protected static final WireMockServer USER_SERVICE =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        POSTGRES.start();
        REDIS.start();
        USER_SERVICE.start();
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);

        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));

        registry.add("user-service.url", USER_SERVICE::baseUrl);
        registry.add("auth-service.url", USER_SERVICE::baseUrl);
        registry.add("service-account.username", () -> "order-service");
        registry.add("service-account.password", () -> "secret");

        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                () -> USER_SERVICE.baseUrl() + "/.well-known/jwks.json");

        registry.add("spring.kafka.listener.auto-startup", () -> "false");
    }

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected OrderRepository orderRepository;

    @Autowired
    protected ItemRepository itemRepository;

    @Autowired
    protected CacheManager cacheManager;

    @Autowired
    protected CircuitBreakerRegistry circuitBreakerRegistry;

    @BeforeEach
    void resetSharedState() {
        USER_SERVICE.resetAll();
        USER_SERVICE.stubFor(post(urlEqualTo("/api/auth/login"))
                .willReturn(okJson("{\"accessToken\":\"test-service-token\"}")));

        jdbcTemplate.execute("TRUNCATE TABLE order_items, orders, items RESTART IDENTITY CASCADE");

        usersCache().clear();
        userServiceBreaker().ifPresent(CircuitBreaker::reset);
    }

    protected Cache usersCache() {
        return Objects.requireNonNull(cacheManager.getCache(CacheConfig.USERS_CACHE),
                "the users cache is not configured");
    }

    protected java.util.Optional<CircuitBreaker> userServiceBreaker() {
        return circuitBreakerRegistry.find("userService");
    }

    protected static UserDto userDto(long id) {
        return new UserDto(id, "John", "Doe", "user" + id + "@example.com");
    }

    protected static String userJson(long id) {
        UserDto user = userDto(id);
        return "{\"id\":" + user.id() + ",\"name\":\"" + user.name() + "\",\"surname\":\""
                + user.surname() + "\",\"email\":\"" + user.email() + "\"}";
    }

    protected void stubUser(long id) {
        USER_SERVICE.stubFor(get(urlEqualTo("/api/users/" + id)).willReturn(okJson(userJson(id))));
    }

    protected void stubUserStatus(long id, int status) {
        USER_SERVICE.stubFor(get(urlEqualTo("/api/users/" + id)).willReturn(aResponse().withStatus(status)));
    }

    protected void verifyUserLookups(long id, int times) {
        USER_SERVICE.verify(times, getRequestedFor(urlEqualTo("/api/users/" + id)));
    }

    protected Order saveOrder(long userId, OrderStatus status) {
        Order order = new Order();
        order.setUserId(userId);
        order.setStatus(status);
        order.setTotalPrice(new BigDecimal("100.00"));
        return orderRepository.saveAndFlush(order);
    }

    protected Order saveOrder(long userId) {
        return saveOrder(userId, OrderStatus.CREATED);
    }

    protected Item saveItem(String name, String price) {
        Item item = new Item();
        item.setName(name);
        item.setPrice(new BigDecimal(price));
        return itemRepository.saveAndFlush(item);
    }
}
