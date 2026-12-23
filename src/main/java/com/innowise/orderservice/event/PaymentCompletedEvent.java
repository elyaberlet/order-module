package com.innowise.orderservice.event;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;

public record PaymentCompletedEvent(

        @JsonProperty("payment_id")
        String paymentId,

        @JsonProperty("order_id")
        Long orderId,

        @JsonProperty("user_id")
        Long userId,

        String status,

        @JsonProperty("payment_amount")
        BigDecimal paymentAmount
) {
}
