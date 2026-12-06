package com.innowise.orderservice.dto;

import com.innowise.orderservice.dto.response.OrderResponse;
import com.innowise.orderservice.dto.response.UserDto;
import com.innowise.orderservice.entity.OrderStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderResponseTest {

    private final OrderResponse withoutUser = new OrderResponse(
            1L, 10L, OrderStatus.PAID, new BigDecimal("5.00"), null, null, List.of(), null, false);

    @Test
    void withUser_shouldFillTheProfileAndMarkItAvailable() {
        UserDto user = new UserDto(10L, "John", "Doe", "john@example.com");

        OrderResponse result = withoutUser.withUser(user);

        assertEquals(user, result.user());
        assertTrue(result.userInfoAvailable());
        assertEquals(withoutUser.id(), result.id());
        assertEquals(withoutUser.status(), result.status());
        assertEquals(withoutUser.totalPrice(), result.totalPrice());
    }

    @Test
    void withUser_shouldMarkTheProfileUnavailableWhenNull() {
        OrderResponse result = withoutUser.withUser(null);

        assertNull(result.user());
        assertFalse(result.userInfoAvailable());
    }
}
