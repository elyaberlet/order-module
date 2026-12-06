package com.innowise.orderservice.entity;

import java.util.Map;
import java.util.Set;

public enum OrderStatus {
    CREATED,
    PAID,
    SHIPPED,
    PAYMENT_FAILED;

    private static final Map<OrderStatus, Set<OrderStatus>> TRANSITIONS = Map.of(
            CREATED, Set.of(PAID, PAYMENT_FAILED),
            PAYMENT_FAILED, Set.of(PAID),
            PAID, Set.of(SHIPPED),
            SHIPPED, Set.of()
    );

    public Set<OrderStatus> allowedTransitions() {
        return TRANSITIONS.get(this);
    }

    public boolean canTransitionTo(OrderStatus target) {
        return target != null && TRANSITIONS.get(this).contains(target);
    }
}
