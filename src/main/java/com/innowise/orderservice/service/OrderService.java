package com.innowise.orderservice.service;

import com.innowise.orderservice.client.UserClient;
import com.innowise.orderservice.dto.request.CreateOrderRequest;
import com.innowise.orderservice.dto.request.OrderItemRequest;
import com.innowise.orderservice.dto.request.UpdateOrderRequest;
import com.innowise.orderservice.dto.response.OrderResponse;
import com.innowise.orderservice.dto.response.UserDto;
import com.innowise.orderservice.entity.Item;
import com.innowise.orderservice.entity.Order;
import com.innowise.orderservice.entity.OrderStatus;
import com.innowise.orderservice.event.PaymentCompletedEvent;
import com.innowise.orderservice.exception.ResourceNotFoundException;
import com.innowise.orderservice.mapper.OrderMapper;
import com.innowise.orderservice.repository.ItemRepository;
import com.innowise.orderservice.repository.OrderRepository;
import com.innowise.orderservice.specification.OrderSpecification;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;
    private final OrderMapper orderMapper;
    private final ItemRepository itemRepository;
    private final UserClient userClient;

    @Transactional
    public OrderResponse create(CreateOrderRequest request) {
        log.info("Creating order for user email: {}", request.email());

        UserDto user = userClient.getUserByEmail(request.email());

        List<OrderItemRequest> lines = mergeDuplicateLines(request.items());
        Map<Long, Item> itemsById = loadItems(lines);

        Order order = orderMapper.toEntity(request);
        order.setUserId(user.id());
        order.setUserEmail(user.email());

        BigDecimal total = BigDecimal.ZERO;
        for (OrderItemRequest line : lines) {
            Item item = itemsById.get(line.itemId());
            order.addItem(orderMapper.toOrderItem(line, item));
            total = total.add(
                    item.getPrice().multiply(BigDecimal.valueOf(line.quantity()))
            );
        }
        order.setTotalPrice(total);

        Order savedOrder = orderRepository.save(order);
        log.info("Order created successfully with id: {}", savedOrder.getId());

        return orderMapper.toResponse(savedOrder, user);
    }

    @Transactional(readOnly = true)
    public OrderResponse getById(Long id) {
        log.debug("Fetching order with id: {}", id);
        return toResponse(findOrderById(id), new HashMap<>());
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> getByUserId(Long userId) {
        log.debug("Fetching orders for user id: {}", userId);

        Map<String, Optional<UserDto>> users = new HashMap<>();
        return orderRepository.findByUserId(userId).stream()
                .map(order -> toResponse(order, users))
                .toList();
    }

    @Transactional(readOnly = true)
    public Page<OrderResponse> getAll(
            Instant createdFrom,
            Instant createdTo,
            List<OrderStatus> statuses,
            Pageable pageable
    ) {
        log.debug(
                "Fetching orders with filters: createdFrom={}, createdTo={}, statuses={}",
                createdFrom, createdTo, statuses
        );

        Specification<Order> specification = Specification
                .where(OrderSpecification.createdFrom(createdFrom))
                .and(OrderSpecification.createdTo(createdTo))
                .and(OrderSpecification.statusIn(statuses));

        Map<String, Optional<UserDto>> users = new HashMap<>();
        return orderRepository.findAll(specification, pageable)
                .map(order -> toResponse(order, users));
    }

    @Transactional
    public OrderResponse update(Long id, UpdateOrderRequest request) {
        log.info("Updating order with id: {}", id);

        Order order = findOrderById(id);
        orderMapper.updateEntity(request, order);
        orderRepository.flush();

        log.info("Order updated successfully with id: {}", id);
        return toResponse(order, new HashMap<>());
    }

    @Transactional
    public void delete(Long id) {
        log.info("Deleting order with id: {}", id);

        orderRepository.delete(findOrderById(id));
        log.info("Order deleted successfully with id: {}", id);
    }

    @Transactional
    public void handlePaymentCompleted(PaymentCompletedEvent event) {
        log.info(
                "Processing payment event: paymentId={}, orderId={}, status={}",
                event.paymentId(),
                event.orderId(),
                event.status()
        );

        Order order = findOrderById(event.orderId());

        if (!order.getUserId().equals(event.userId())) {
            log.error(
                    "Payment event userId does not match order owner. Order id: {}",
                    event.orderId()
            );
            return;
        }

        if (order.getTotalPrice().compareTo(event.paymentAmount()) != 0) {
            log.error(
                    "Payment amount does not match order total. Order id: {}",
                    event.orderId()
            );
            return;
        }

        if (order.getStatus() != OrderStatus.CREATED) {
            log.warn(
                    "Order {} is not in CREATED status. Current status: {}",
                    event.orderId(),
                    order.getStatus()
            );
            return;
        }

        switch (event.status()) {
            case "SUCCESS" -> order.setStatus(OrderStatus.PAID);
            case "FAILED" -> order.setStatus(OrderStatus.PAYMENT_FAILED);
            default -> {
                log.warn("Unknown payment status: {}", event.status());
                return;
            }
        }

        orderRepository.save(order);

        log.info(
                "Order {} status updated to {}",
                order.getId(),
                order.getStatus()
        );
    }

    private OrderResponse toResponse(
            Order order,
            Map<String, Optional<UserDto>> users
    ) {
        UserDto user = users
                .computeIfAbsent(order.getUserEmail(), this::resolveUser)
                .orElse(null);

        return orderMapper.toResponse(order, user);
    }

    private Optional<UserDto> resolveUser(String email) {
        try {
            return Optional.ofNullable(userClient.getUserByEmail(email));
        } catch (ResourceNotFoundException exception) {
            log.warn("User with email {} was not found in User Service", email);
            return Optional.empty();
        }
    }

    private Order findOrderById(Long id) {
        return orderRepository.findById(id)
                .orElseThrow(() -> {
                    log.warn("Order with id {} not found", id);
                    return new ResourceNotFoundException("Order " + id + " not found");
                });
    }

    private List<OrderItemRequest> mergeDuplicateLines(
            List<OrderItemRequest> lines
    ) {
        Map<Long, Integer> quantities = new LinkedHashMap<>();

        for (OrderItemRequest line : lines) {
            quantities.merge(line.itemId(), line.quantity(), Integer::sum);
        }

        return quantities.entrySet().stream()
                .map(entry -> new OrderItemRequest(entry.getKey(), entry.getValue()))
                .toList();
    }

    private Map<Long, Item> loadItems(List<OrderItemRequest> lines) {
        List<Long> ids = lines.stream()
                .map(OrderItemRequest::itemId)
                .toList();

        Map<Long, Item> found = new HashMap<>();

        for (Item item : itemRepository.findAllById(ids)) {
            found.put(item.getId(), item);
        }

        List<Long> missing = ids.stream()
                .filter(id -> !found.containsKey(id))
                .toList();

        if (!missing.isEmpty()) {
            log.warn("Items not found: {}", missing);
            throw new ResourceNotFoundException("Items not found: " + missing);
        }

        return found;
    }
}
