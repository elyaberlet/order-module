package com.innowise.orderservice.exception;

import com.innowise.orderservice.entity.OrderStatus;

public class InvalidOrderStatusTransitionException extends RuntimeException {

    public InvalidOrderStatusTransitionException(OrderStatus from, OrderStatus to) {
        super("Order status cannot be changed from " + from + " to " + to);
    }
}
