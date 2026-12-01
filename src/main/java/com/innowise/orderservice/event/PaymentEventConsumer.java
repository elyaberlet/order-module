package com.innowise.orderservice.event;

import com.innowise.orderservice.service.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentEventConsumer {

    private final OrderService orderService;

    @KafkaListener(
            topics = "${app.kafka.payment-events-topic:payment-events}",
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void consume(PaymentCompletedEvent event) {
        log.info(
                "Received payment event: paymentId={}, orderId={}, status={}",
                event.paymentId(),
                event.orderId(),
                event.status()
        );

        orderService.handlePaymentCompleted(event);
    }
}
