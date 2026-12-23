package com.innowise.orderservice.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.innowise.orderservice.dto.request.CreateOrderRequest;
import com.innowise.orderservice.dto.request.OrderItemRequest;
import com.innowise.orderservice.dto.request.UpdateOrderRequest;
import com.innowise.orderservice.entity.Item;
import com.innowise.orderservice.entity.Order;
import com.innowise.orderservice.entity.OrderStatus;
import com.innowise.orderservice.security.TestJwt;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OrderIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private ObjectMapper objectMapper;

    private String statusInDb(Long orderId) {
        return jdbcTemplate.queryForObject("select status from orders where id = ?", String.class, orderId);
    }

    private String json(Object body) throws Exception {
        return objectMapper.writeValueAsString(body);
    }

    @Test
    void create_shouldPersistTheOrderInPostgresAndReturnTheUserProfile() throws Exception {
        stubUser(10L);
        Item item = saveItem("Laptop", "50.00");

        CreateOrderRequest request = new CreateOrderRequest(
                List.of(new OrderItemRequest(item.getId(), 2)));

        mockMvc.perform(post("/api/orders")
                        .with(TestJwt.user(10L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value(10))
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andExpect(jsonPath("$.totalPrice").value(100.00))
                .andExpect(jsonPath("$.userInfoAvailable").value(true))
                .andExpect(jsonPath("$.user.name").value("John"));

        assertEquals(1L, jdbcTemplate.queryForObject("select count(*) from orders", Long.class));
        assertEquals(1L, jdbcTemplate.queryForObject("select count(*) from order_items", Long.class));
        assertEquals(10L, jdbcTemplate.queryForObject("select user_id from orders", Long.class));
    }

    @Test
    void create_shouldIgnoreAnEmailInTheBodyAndUseTheUserFromTheToken() throws Exception {
        stubUser(10L);
        Item item = saveItem("Laptop", "50.00");

        String body = "{\"email\":\"victim@example.com\",\"items\":[{\"itemId\":" + item.getId()
                + ",\"quantity\":1}]}";

        mockMvc.perform(post("/api/orders")
                        .with(TestJwt.user(10L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value(10));

        assertEquals(10L, jdbcTemplate.queryForObject("select user_id from orders", Long.class));
        verifyUserLookups(10L, 1);
    }

    @Test
    void create_shouldReturnNotFoundWhenTheUserDoesNotExist() throws Exception {
        stubUserStatus(10L, 404);
        Item item = saveItem("Laptop", "50.00");

        CreateOrderRequest request = new CreateOrderRequest(
                List.of(new OrderItemRequest(item.getId(), 1)));

        mockMvc.perform(post("/api/orders")
                        .with(TestJwt.user(10L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isNotFound());

        assertEquals(0L, jdbcTemplate.queryForObject("select count(*) from orders", Long.class));
    }

    @Test
    void create_shouldBeForbiddenForATokenWithoutUserId() throws Exception {
        Item item = saveItem("Laptop", "50.00");

        CreateOrderRequest request = new CreateOrderRequest(
                List.of(new OrderItemRequest(item.getId(), 1)));

        mockMvc.perform(post("/api/orders")
                        .with(SecurityMockMvcRequestPostProcessors.jwt()
                                .authorities(new SimpleGrantedAuthority("ROLE_USER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(request)))
                .andExpect(status().isForbidden());

        assertEquals(0L, jdbcTemplate.queryForObject("select count(*) from orders", Long.class));
    }

    @Test
    void getAll_shouldReturnOnlyOwnOrdersForUserAndAllOrdersForAdmin() throws Exception {
        stubUser(10L);
        stubUser(20L);
        saveOrder(10L);
        saveOrder(10L);
        saveOrder(20L);

        mockMvc.perform(get("/api/orders").with(TestJwt.user(10L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].userId").value(10))
                .andExpect(jsonPath("$.content[1].userId").value(10));

        mockMvc.perform(get("/api/orders").with(TestJwt.admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(3));
    }

    @Test
    void lists_shouldReturnTheNewestOrdersFirstByDefaultAndHonourAnExplicitSort() throws Exception {
        stubUser(10L);
        Order older = saveOrder(10L);
        Order newer = saveOrder(10L);

        mockMvc.perform(get("/api/orders").with(TestJwt.admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(newer.getId()))
                .andExpect(jsonPath("$.content[1].id").value(older.getId()));

        mockMvc.perform(get("/api/orders/user/{userId}", 10L).with(TestJwt.admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(newer.getId()))
                .andExpect(jsonPath("$.content[1].id").value(older.getId()));

        mockMvc.perform(get("/api/orders").param("sort", "id,asc").with(TestJwt.admin()))
                .andExpect(jsonPath("$.content[0].id").value(older.getId()));
    }

    @Test
    void getByUserId_shouldBePaged() throws Exception {
        stubUser(10L);
        saveOrder(10L);
        saveOrder(10L);
        saveOrder(10L);
        saveOrder(20L);

        mockMvc.perform(get("/api/orders/user/{userId}", 10L)
                        .param("page", "0").param("size", "2")
                        .with(TestJwt.admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.page.totalElements").value(3))
                .andExpect(jsonPath("$.page.totalPages").value(2));
    }

    @Test
    void getAll_shouldFilterByStartDateEndDateAndStatus() throws Exception {
        stubUser(10L);
        saveOrder(10L, OrderStatus.CREATED);
        saveOrder(10L, OrderStatus.PAID);
        saveOrder(10L, OrderStatus.PAID);

        mockMvc.perform(get("/api/orders")
                        .param("status", "PAID")
                        .param("startDate", "2000-01-01T00:00:00Z")
                        .param("endDate", "2100-01-01T00:00:00Z")
                        .with(TestJwt.admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(2));

        mockMvc.perform(get("/api/orders")
                        .param("endDate", "2000-01-01T00:00:00Z")
                        .with(TestJwt.admin()))
                .andExpect(jsonPath("$.page.totalElements").value(0));
    }

    @Test
    void getById_shouldReturnOwnOrderAndForbidForeignOne() throws Exception {
        stubUser(10L);
        Order own = saveOrder(10L);
        Order foreign = saveOrder(20L);

        mockMvc.perform(get("/api/orders/{id}", own.getId()).with(TestJwt.user(10L)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/orders/{id}", foreign.getId()).with(TestJwt.user(10L)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void getById_shouldReturnNotFoundForUnknownOrder() throws Exception {
        mockMvc.perform(get("/api/orders/{id}", 999L).with(TestJwt.admin()))
                .andExpect(status().isNotFound());
    }

    @Test
    void getByUserId_shouldBeAvailableOnlyForAdmin() throws Exception {
        stubUser(10L);
        saveOrder(10L);

        mockMvc.perform(get("/api/orders/user/{userId}", 10L).with(TestJwt.user(10L)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/orders/user/{userId}", 10L).with(TestJwt.admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].userId").value(10))
                .andExpect(jsonPath("$.page.totalElements").value(1));
    }

    @Test
    void requests_shouldBeRejectedWithoutAToken() throws Exception {
        Order order = saveOrder(10L);

        mockMvc.perform(get("/api/orders/{id}", order.getId())).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/orders")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/items")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/orders/{id}", order.getId())).andExpect(status().isUnauthorized());
    }

    @Test
    void update_shouldApplyAnAllowedTransitionForAdmin() throws Exception {
        stubUser(10L);
        Order order = saveOrder(10L);

        mockMvc.perform(put("/api/orders/{id}", order.getId())
                        .with(TestJwt.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(new UpdateOrderRequest(OrderStatus.PAID))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.user.name").value("John"));

        assertEquals("PAID", statusInDb(order.getId()));
    }

    @Test
    void update_shouldReturnConflictForATransitionThatIsNotAllowed() throws Exception {
        Order shipped = saveOrder(10L, OrderStatus.SHIPPED);
        Order created = saveOrder(10L, OrderStatus.CREATED);

        mockMvc.perform(put("/api/orders/{id}", shipped.getId())
                        .with(TestJwt.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(new UpdateOrderRequest(OrderStatus.CREATED))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));

        mockMvc.perform(put("/api/orders/{id}", created.getId())
                        .with(TestJwt.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(new UpdateOrderRequest(OrderStatus.SHIPPED))))
                .andExpect(status().isConflict());

        assertEquals("SHIPPED", statusInDb(shipped.getId()));
        assertEquals("CREATED", statusInDb(created.getId()));
    }

    @Test
    void update_shouldForbidARegularUserToChangeTheStatusEvenOfOwnOrder() throws Exception {
        Order order = saveOrder(10L);

        mockMvc.perform(put("/api/orders/{id}", order.getId())
                        .with(TestJwt.user(10L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(new UpdateOrderRequest(OrderStatus.PAID))))
                .andExpect(status().isForbidden());

        assertEquals("CREATED", statusInDb(order.getId()));
    }

    @Test
    void delete_shouldSoftDeleteOwnOrderAndForbidForeignOne() throws Exception {
        Order own = saveOrder(10L);
        Order foreign = saveOrder(20L);

        mockMvc.perform(delete("/api/orders/{id}", foreign.getId()).with(TestJwt.user(10L)))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/orders/{id}", own.getId()).with(TestJwt.user(10L)))
                .andExpect(status().isNoContent());

        assertEquals(Boolean.TRUE, jdbcTemplate.queryForObject(
                "select deleted from orders where id = ?", Boolean.class, own.getId()));
        assertEquals(Boolean.FALSE, jdbcTemplate.queryForObject(
                "select deleted from orders where id = ?", Boolean.class, foreign.getId()));
    }

    @Test
    void items_shouldBeReadableByUserButWritableOnlyByAdmin() throws Exception {
        saveItem("Laptop", "50.00");
        String body = "{\"name\":\"Mouse\",\"price\":10.00}";

        mockMvc.perform(get("/api/items").with(TestJwt.user(10L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].name").value("Laptop"));

        mockMvc.perform(post("/api/items")
                        .with(TestJwt.user(10L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/items")
                        .with(TestJwt.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Mouse"));
    }
}
