
package com.innowise.orderservice.event;

import com.innowise.orderservice.service.OrderService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class PaymentEventConsumerTest {

    @Mock
    private OrderService orderService;

    @InjectMocks
    private PaymentEventConsumer paymentEventConsumer;

    @Test
    void consumeShouldDelegateSuccessfulPaymentEvent() {
        PaymentCompletedEvent event = new PaymentCompletedEvent(
                "payment-1",
                100L,
                10L,
                "SUCCESS",
                new BigDecimal("150.00")
        );

        paymentEventConsumer.consume(event);

        verify(orderService).handlePaymentCompleted(event);
    }

    @Test
    void consumeShouldDelegateFailedPaymentEvent() {
        PaymentCompletedEvent event = new PaymentCompletedEvent(
                "payment-2",
                101L,
                10L,
                "FAILED",
                new BigDecimal("200.00")
        );

        paymentEventConsumer.consume(event);

        verify(orderService).handlePaymentCompleted(event);
    }
}
