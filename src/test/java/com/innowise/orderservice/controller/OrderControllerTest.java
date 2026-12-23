package com.innowise.orderservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.innowise.orderservice.config.SecurityConfig;
import com.innowise.orderservice.dto.request.CreateOrderRequest;
import com.innowise.orderservice.dto.request.OrderItemRequest;
import com.innowise.orderservice.dto.request.UpdateOrderRequest;
import com.innowise.orderservice.dto.response.OrderResponse;
import com.innowise.orderservice.entity.OrderStatus;
import com.innowise.orderservice.exception.InvalidOrderStatusTransitionException;
import com.innowise.orderservice.exception.ResourceNotFoundException;
import com.innowise.orderservice.exception.UserServiceUnavailableException;
import com.innowise.orderservice.security.AuthenticatedUser;
import com.innowise.orderservice.security.TestJwt;
import com.innowise.orderservice.service.OrderService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = OrderController.class,
        properties = "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost/jwks")
@Import(SecurityConfig.class)
class OrderControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private OrderService orderService;

    // Required by the resource server configuration; tokens are injected with TestJwt instead.
    @MockBean
    private JwtDecoder jwtDecoder;

    private OrderResponse orderResponse(OrderStatus status) {
        return new OrderResponse(1L, 10L, status, new BigDecimal("200.00"),
                null, null, List.of(), null, false);
    }

    private CreateOrderRequest validCreateRequest() {
        return new CreateOrderRequest(List.of(new OrderItemRequest(1L, 2)));
    }

    @Test
    void create_shouldReturnCreatedAndPassTheUserFromTheTokenToTheService() throws Exception {
        when(orderService.create(any(CreateOrderRequest.class), eq(10L)))
                .thenReturn(orderResponse(OrderStatus.CREATED));

        mockMvc.perform(post("/api/orders").with(TestJwt.user(10L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validCreateRequest())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.userId").value(10))
                .andExpect(jsonPath("$.status").value("CREATED"));

        verify(orderService).create(any(CreateOrderRequest.class), eq(10L));
    }

    @Test
    void create_shouldIgnoreAnEmailSentInTheBody() throws Exception {
        when(orderService.create(any(CreateOrderRequest.class), eq(10L)))
                .thenReturn(orderResponse(OrderStatus.CREATED));

        mockMvc.perform(post("/api/orders").with(TestJwt.user(10L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"victim@example.com\",\"items\":[{\"itemId\":1,\"quantity\":2}]}"))
                .andExpect(status().isCreated());

        verify(orderService).create(any(CreateOrderRequest.class), eq(10L));
    }

    @Test
    void create_shouldReturnForbiddenWhenTheTokenHasNoUserId() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .with(SecurityMockMvcRequestPostProcessors.jwt()
                                .authorities(new SimpleGrantedAuthority("ROLE_USER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validCreateRequest())))
                .andExpect(status().isForbidden());

        verifyNoInteractions(orderService);
    }

    @Test
    void create_shouldReturnBadRequestWhenItemsAreEmpty() throws Exception {
        CreateOrderRequest request = new CreateOrderRequest(List.of());

        mockMvc.perform(post("/api/orders").with(TestJwt.user(10L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(orderService);
    }

    @Test
    void create_shouldReturnBadRequestWhenBodyIsMalformed() throws Exception {
        mockMvc.perform(post("/api/orders").with(TestJwt.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid request body"));

        verifyNoInteractions(orderService);
    }

    @Test
    void create_shouldReturnServiceUnavailableWhenUserServiceIsDown() throws Exception {
        when(orderService.create(any(CreateOrderRequest.class), eq(10L)))
                .thenThrow(new UserServiceUnavailableException("User Service is currently unavailable"));

        mockMvc.perform(post("/api/orders").with(TestJwt.user(10L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validCreateRequest())))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503));
    }

    @Test
    void getById_shouldReturnOrder() throws Exception {
        when(orderService.getById(eq(1L), any(AuthenticatedUser.class))).thenReturn(orderResponse(OrderStatus.CREATED));

        mockMvc.perform(get("/api/orders/1").with(TestJwt.admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.status").value("CREATED"));
    }

    @Test
    void getById_shouldReturnNotFoundWhenOrderDoesNotExist() throws Exception {
        when(orderService.getById(eq(999L), any(AuthenticatedUser.class))).thenThrow(new ResourceNotFoundException("Order 999 not found"));

        mockMvc.perform(get("/api/orders/999").with(TestJwt.admin()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Order 999 not found"));
    }

    @Test
    void getByUserId_shouldReturnPagedOrders() throws Exception {
        when(orderService.getByUserId(eq(10L), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(orderResponse(OrderStatus.CREATED)), PageRequest.of(0, 10), 1));

        mockMvc.perform(get("/api/orders/user/10").with(TestJwt.admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(1))
                .andExpect(jsonPath("$.page.totalElements").value(1));
    }

    @Test
    void getByUserId_shouldSortByCreationDateDescendingByDefault() throws Exception {
        when(orderService.getByUserId(eq(10L), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

        mockMvc.perform(get("/api/orders/user/10").with(TestJwt.admin()))
                .andExpect(status().isOk());

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(orderService).getByUserId(eq(10L), pageable.capture());
        assertEquals(Sort.Direction.DESC, pageable.getValue().getSort().getOrderFor("createdAt").getDirection());
        assertEquals(Sort.Direction.DESC, pageable.getValue().getSort().getOrderFor("id").getDirection());
    }

    @Test
    void getAll_shouldSortByCreationDateDescendingByDefault() throws Exception {
        when(orderService.getAll(isNull(), isNull(), isNull(), any(Pageable.class), any(AuthenticatedUser.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

        mockMvc.perform(get("/api/orders").with(TestJwt.admin()))
                .andExpect(status().isOk());

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(orderService).getAll(
                isNull(), isNull(), isNull(), pageable.capture(), any(AuthenticatedUser.class));
        assertEquals(Sort.Direction.DESC, pageable.getValue().getSort().getOrderFor("createdAt").getDirection());
        assertEquals(Sort.Direction.DESC, pageable.getValue().getSort().getOrderFor("id").getDirection());
    }

    @Test
    void getAll_shouldLetTheClientOverrideTheSort() throws Exception {
        when(orderService.getAll(isNull(), isNull(), isNull(), any(Pageable.class), any(AuthenticatedUser.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

        mockMvc.perform(get("/api/orders").param("sort", "totalPrice,asc").with(TestJwt.admin()))
                .andExpect(status().isOk());

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(orderService).getAll(
                isNull(), isNull(), isNull(), pageable.capture(), any(AuthenticatedUser.class));
        assertEquals(Sort.Direction.ASC, pageable.getValue().getSort().getOrderFor("totalPrice").getDirection());
    }

    @Test
    void getAll_shouldReturnPagedOrders() throws Exception {
        when(orderService.getAll(isNull(), isNull(), isNull(), any(Pageable.class), any(AuthenticatedUser.class)))
                .thenReturn(new PageImpl<>(List.of(orderResponse(OrderStatus.CREATED)), PageRequest.of(0, 10), 1));

        mockMvc.perform(get("/api/orders").with(TestJwt.admin()).param("page", "0").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(1))
                .andExpect(jsonPath("$.page.totalElements").value(1))
                .andExpect(jsonPath("$.page.totalPages").value(1));
    }

    @Test
    void getAll_shouldPassFiltersToService() throws Exception {
        Instant from = Instant.parse("2026-01-01T00:00:00Z");
        Instant to = Instant.parse("2026-01-31T23:59:59Z");
        List<OrderStatus> statuses = List.of(OrderStatus.CREATED, OrderStatus.PAID);

        when(orderService.getAll(eq(from), eq(to), eq(statuses), any(Pageable.class), any(AuthenticatedUser.class)))
                .thenReturn(new PageImpl<>(List.of(orderResponse(OrderStatus.PAID)), PageRequest.of(0, 10), 1));

        mockMvc.perform(get("/api/orders").with(TestJwt.admin())
                        .param("startDate", "2026-01-01T00:00:00Z")
                        .param("endDate", "2026-01-31T23:59:59Z")
                        .param("status", "CREATED", "PAID"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].status").value("PAID"));

        verify(orderService).getAll(eq(from), eq(to), eq(statuses), any(Pageable.class), any(AuthenticatedUser.class));
    }

    @Test
    void getAll_shouldReturnBadRequestWhenDateIsInvalid() throws Exception {
        mockMvc.perform(get("/api/orders").with(TestJwt.admin()).param("startDate", "not-a-date"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for parameter: startDate"));

        verifyNoInteractions(orderService);
    }

    @Test
    void getAll_shouldReturnBadRequestWhenStatusIsUnknown() throws Exception {
        mockMvc.perform(get("/api/orders").with(TestJwt.admin()).param("status", "UNKNOWN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for parameter: status"));

        verifyNoInteractions(orderService);
    }

    @Test
    void update_shouldReturnUpdatedOrder() throws Exception {
        when(orderService.update(eq(1L), any(UpdateOrderRequest.class), any(AuthenticatedUser.class)))
                .thenReturn(orderResponse(OrderStatus.PAID));

        mockMvc.perform(put("/api/orders/1").with(TestJwt.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateOrderRequest(OrderStatus.PAID))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"));
    }

    @Test
    void update_shouldReturnBadRequestWhenStatusIsNull() throws Exception {
        mockMvc.perform(put("/api/orders/1").with(TestJwt.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateOrderRequest(null))))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(orderService);
    }

    @Test
    void update_shouldReturnNotFoundWhenOrderDoesNotExist() throws Exception {
        when(orderService.update(eq(999L), any(UpdateOrderRequest.class), any(AuthenticatedUser.class)))
                .thenThrow(new ResourceNotFoundException("Order 999 not found"));

        mockMvc.perform(put("/api/orders/999").with(TestJwt.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateOrderRequest(OrderStatus.PAID))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Order 999 not found"));
    }

    @Test
    void delete_shouldReturnNoContent() throws Exception {
        mockMvc.perform(delete("/api/orders/1").with(TestJwt.admin()))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(orderService).delete(eq(1L), any(AuthenticatedUser.class));
    }

    @Test
    void delete_shouldReturnNotFoundWhenOrderDoesNotExist() throws Exception {
        doThrow(new ResourceNotFoundException("Order 999 not found"))
                .when(orderService).delete(eq(999L), any(AuthenticatedUser.class));

        mockMvc.perform(delete("/api/orders/999").with(TestJwt.admin()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Order 999 not found"));
    }

    @Test
    void unsupportedHttpMethod_shouldReturnMethodNotAllowed() throws Exception {
        mockMvc.perform(patch("/api/orders/1").with(TestJwt.admin()))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.status").value(405));
    }

    @Test
    void anyEndpoint_shouldReturnUnauthorizedWithoutToken() throws Exception {
        mockMvc.perform(get("/api/orders/1")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/orders")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/orders/user/10")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/orders/1")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validCreateRequest())))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(orderService);
    }

    @Test
    void getByUserId_shouldReturnForbiddenForRegularUser() throws Exception {
        mockMvc.perform(get("/api/orders/user/10").with(TestJwt.user(10L)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));

        verifyNoInteractions(orderService);
    }

    @Test
    void getById_shouldPassCallerFromTokenToService() throws Exception {
        when(orderService.getById(eq(1L), any(AuthenticatedUser.class)))
                .thenReturn(orderResponse(OrderStatus.CREATED));

        mockMvc.perform(get("/api/orders/1").with(TestJwt.user(10L)))
                .andExpect(status().isOk());

        verify(orderService).getById(1L, new AuthenticatedUser(10L, false));
    }

    @Test
    void getById_shouldMarkAdminCaller() throws Exception {
        when(orderService.getById(eq(1L), any(AuthenticatedUser.class)))
                .thenReturn(orderResponse(OrderStatus.CREATED));

        mockMvc.perform(get("/api/orders/1").with(TestJwt.admin()))
                .andExpect(status().isOk());

        verify(orderService).getById(1L, new AuthenticatedUser(1L, true));
    }

    @Test
    void getById_shouldReturnForbiddenWhenOrderBelongsToSomeoneElse() throws Exception {
        when(orderService.getById(eq(5L), any(AuthenticatedUser.class)))
                .thenThrow(new AccessDeniedException("Access to order 5 is denied"));

        mockMvc.perform(get("/api/orders/5").with(TestJwt.user(10L)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value("Access denied"));
    }

    @Test
    void getAll_shouldPassCallerFromTokenToService() throws Exception {
        when(orderService.getAll(isNull(), isNull(), isNull(), any(Pageable.class), any(AuthenticatedUser.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 10), 0));

        mockMvc.perform(get("/api/orders").with(TestJwt.user(10L)))
                .andExpect(status().isOk());

        verify(orderService).getAll(
                isNull(), isNull(), isNull(), any(Pageable.class), eq(new AuthenticatedUser(10L, false)));
    }

    @Test
    void update_shouldReturnConflictWhenStatusTransitionIsNotAllowed() throws Exception {
        when(orderService.update(eq(1L), any(UpdateOrderRequest.class), any(AuthenticatedUser.class)))
                .thenThrow(new InvalidOrderStatusTransitionException(OrderStatus.SHIPPED, OrderStatus.CREATED));

        mockMvc.perform(put("/api/orders/1")
                        .with(TestJwt.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateOrderRequest(OrderStatus.CREATED))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("Order status cannot be changed from SHIPPED to CREATED"));
    }

    @Test
    void update_shouldReturnForbiddenWhenOrderBelongsToSomeoneElse() throws Exception {
        when(orderService.update(eq(5L), any(UpdateOrderRequest.class), any(AuthenticatedUser.class)))
                .thenThrow(new AccessDeniedException("Access to order 5 is denied"));

        mockMvc.perform(put("/api/orders/5")
                        .with(TestJwt.user(10L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateOrderRequest(OrderStatus.PAID))))
                .andExpect(status().isForbidden());
    }

    @Test
    void delete_shouldReturnForbiddenWhenOrderBelongsToSomeoneElse() throws Exception {
        doThrow(new AccessDeniedException("Access to order 5 is denied"))
                .when(orderService).delete(eq(5L), any(AuthenticatedUser.class));

        mockMvc.perform(delete("/api/orders/5").with(TestJwt.user(10L)))
                .andExpect(status().isForbidden());
    }
}

