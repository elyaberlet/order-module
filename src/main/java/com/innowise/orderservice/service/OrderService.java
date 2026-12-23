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
import com.innowise.orderservice.exception.InvalidOrderStatusTransitionException;
import com.innowise.orderservice.exception.ResourceNotFoundException;
import com.innowise.orderservice.exception.UserServiceUnavailableException;
import com.innowise.orderservice.mapper.OrderMapper;
import com.innowise.orderservice.repository.ItemRepository;
import com.innowise.orderservice.repository.OrderRepository;
import com.innowise.orderservice.security.AuthenticatedUser;
import com.innowise.orderservice.specification.OrderSpecification;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

@Slf4j
@Service
public class OrderService {

    private static final Set<OrderStatus> USER_SETTABLE_STATUSES = EnumSet.noneOf(OrderStatus.class);

    private final OrderRepository orderRepository;
    private final OrderMapper orderMapper;
    private final ItemRepository itemRepository;
    private final UserLookupService userLookup;

    private final TransactionTemplate writeTransaction;
    private final TransactionTemplate readTransaction;

    public OrderService(
            OrderRepository orderRepository,
            OrderMapper orderMapper,
            ItemRepository itemRepository,
            UserLookupService userLookup,
            PlatformTransactionManager transactionManager
    ) {
        this.orderRepository = orderRepository;
        this.orderMapper = orderMapper;
        this.itemRepository = itemRepository;
        this.userLookup = userLookup;

        this.writeTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
    }

    public OrderResponse create(CreateOrderRequest request, Long userId) {
        if (userId == null) {
            throw new AccessDeniedException("The token does not identify a user");
        }

        UserDto user = userLookup.getById(userId);
        log.info("Creating order for user id: {}", userId);

        return inTransaction(writeTransaction, () -> createOrder(request, user));
    }

    private OrderResponse createOrder(CreateOrderRequest request, UserDto user) {
        List<OrderItemRequest> lines = mergeDuplicateLines(request.items());
        Map<Long, Item> itemsById = loadItems(lines);

        Order order = new Order();
        order.setUserId(user.id());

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

    public OrderResponse getById(Long id, AuthenticatedUser caller) {
        log.debug("Fetching order with id: {}", id);

        OrderResponse order = inTransaction(readTransaction,
                () -> orderMapper.toResponse(findAccessibleOrder(id, caller), null));

        return withUser(order, new HashMap<>());
    }

    public Page<OrderResponse> getByUserId(Long userId, Pageable pageable) {
        log.debug("Fetching orders for user id: {}", userId);

        Page<OrderResponse> page = inTransaction(readTransaction,
                () -> orderRepository.findByUserId(userId, pageable)
                        .map(order -> orderMapper.toResponse(order, null)));

        Map<Long, Optional<UserDto>> users = new HashMap<>();
        return page.map(order -> withUser(order, users));
    }

    public Page<OrderResponse> getAll(
            Instant createdFrom,
            Instant createdTo,
            List<OrderStatus> statuses,
            Pageable pageable,
            AuthenticatedUser caller
    ) {
        log.debug(
                "Fetching orders with filters: createdFrom={}, createdTo={}, statuses={}",
                createdFrom, createdTo, statuses
        );

        Specification<Order> specification =
                buildSpecification(createdFrom, createdTo, statuses, caller);

        Page<OrderResponse> page = inTransaction(readTransaction,
                () -> orderRepository.findAll(specification, pageable)
                        .map(order -> orderMapper.toResponse(order, null)));

        Map<Long, Optional<UserDto>> users = new HashMap<>();
        return page.map(order -> withUser(order, users));
    }

    private Specification<Order> buildSpecification(
            Instant createdFrom,
            Instant createdTo,
            List<OrderStatus> statuses,
            AuthenticatedUser caller
    ) {
        Specification<Order> specification = Specification
                .where(OrderSpecification.createdFrom(createdFrom))
                .and(OrderSpecification.createdTo(createdTo))
                .and(OrderSpecification.statusIn(statuses));

        if (!caller.admin()) {
            specification = specification.and(OrderSpecification.ownedBy(caller.id()));
        }
        return specification;
    }

    public OrderResponse update(Long id, UpdateOrderRequest request, AuthenticatedUser caller) {
        log.info("Updating order with id: {}", id);

        OrderResponse updated = inTransaction(writeTransaction,
                () -> applyUpdate(id, request, caller));

        log.info("Order updated successfully with id: {}", id);
        return withUser(updated, new HashMap<>());
    }

    private OrderResponse applyUpdate(Long id, UpdateOrderRequest request, AuthenticatedUser caller) {
        Order order = findAccessibleOrder(id, caller);
        validateStatusChange(order, request.status(), caller);

        orderMapper.updateEntity(request, order);
        orderRepository.flush();

        return orderMapper.toResponse(order, null);
    }

    private void validateStatusChange(Order order, OrderStatus target, AuthenticatedUser caller) {
        if (!caller.admin() && !USER_SETTABLE_STATUSES.contains(target)) {
            log.warn("User {} tried to set status {} on order {}", caller.id(), target, order.getId());
            throw new AccessDeniedException("Changing the order status to " + target + " is not allowed");
        }

        if (!order.getStatus().canTransitionTo(target)) {
            log.warn("Rejected status change of order {}: {} -> {}", order.getId(), order.getStatus(), target);
            throw new InvalidOrderStatusTransitionException(order.getStatus(), target);
        }
    }

    public void delete(Long id, AuthenticatedUser caller) {
        log.info("Deleting order with id: {}", id);

        writeTransaction.executeWithoutResult(
                status -> orderRepository.delete(findAccessibleOrder(id, caller)));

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

    private <T> T inTransaction(TransactionTemplate template, Supplier<T> work) {
        return template.execute(status -> work.get());
    }

    private OrderResponse withUser(OrderResponse order, Map<Long, Optional<UserDto>> users) {
        UserDto user = users
                .computeIfAbsent(order.userId(), this::resolveUser)
                .orElse(null);

        return order.withUser(user);
    }

    private Optional<UserDto> resolveUser(Long userId) {
        try {
            return Optional.ofNullable(userLookup.getById(userId));
        } catch (ResourceNotFoundException exception) {
            log.warn("User {} was not found in User Service", userId);
            return Optional.empty();
        } catch (UserServiceUnavailableException exception) {
            log.warn("User Service unavailable, returning order without user info (userId={})", userId);
            return Optional.empty();
        }
    }

    private Order findAccessibleOrder(Long id, AuthenticatedUser caller) {
        Order order = findOrderById(id);

        if (!caller.admin() && !order.getUserId().equals(caller.id())) {
            log.warn("User {} tried to access order {} of user {}",
                    caller.id(), id, order.getUserId());
            throw new AccessDeniedException("Access to order " + id + " is denied");
        }
        return order;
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
