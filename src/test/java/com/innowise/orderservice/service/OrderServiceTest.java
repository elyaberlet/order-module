package com.innowise.orderservice.service;

import com.innowise.orderservice.dto.request.CreateOrderRequest;
import com.innowise.orderservice.dto.request.OrderItemRequest;
import com.innowise.orderservice.dto.request.UpdateOrderRequest;
import com.innowise.orderservice.dto.response.OrderResponse;
import com.innowise.orderservice.dto.response.UserDto;
import com.innowise.orderservice.entity.Item;
import com.innowise.orderservice.entity.Order;
import com.innowise.orderservice.entity.OrderItem;
import com.innowise.orderservice.entity.OrderStatus;
import com.innowise.orderservice.event.PaymentCompletedEvent;
import com.innowise.orderservice.exception.InvalidOrderStatusTransitionException;
import com.innowise.orderservice.exception.ResourceNotFoundException;
import com.innowise.orderservice.exception.UserServiceUnavailableException;
import com.innowise.orderservice.mapper.OrderMapper;
import com.innowise.orderservice.repository.ItemRepository;
import com.innowise.orderservice.repository.OrderRepository;
import com.innowise.orderservice.security.AuthenticatedUser;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    private static final AuthenticatedUser ADMIN = new AuthenticatedUser(1L, true);
    private static final AuthenticatedUser OWNER = new AuthenticatedUser(10L, false);
    private static final AuthenticatedUser STRANGER = new AuthenticatedUser(20L, false);

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OrderMapper orderMapper;

    @Mock
    private ItemRepository itemRepository;

    @Mock
    private UserLookupService userLookup;

    @Mock
    private PlatformTransactionManager transactionManager;

    @InjectMocks
    private OrderService orderService;

    @Test
    void create_shouldCalculateTotalPriceAndSaveOrderForTheUserFromTheToken() {
        UserDto user = new UserDto(10L, "John", "Doe", "customer@example.com");

        CreateOrderRequest request = new CreateOrderRequest(
                List.of(
                        new OrderItemRequest(1L, 2),
                        new OrderItemRequest(2L, 3)
                )
        );

        Item item1 = new Item();
        item1.setId(1L);
        item1.setName("Keyboard");
        item1.setPrice(new BigDecimal("25.00"));

        Item item2 = new Item();
        item2.setId(2L);
        item2.setName("Mouse");
        item2.setPrice(new BigDecimal("10.00"));

        OrderResponse expectedResponse = mock(OrderResponse.class);

        when(userLookup.getById(10L)).thenReturn(user);

        when(itemRepository.findAllById(List.of(1L, 2L)))
                .thenReturn(List.of(item1, item2));

        when(orderMapper.toOrderItem(
                any(OrderItemRequest.class),
                any(Item.class)
        )).thenAnswer(invocation -> {
            OrderItemRequest line = invocation.getArgument(0);

            OrderItem orderItem = new OrderItem();
            orderItem.setQuantity(line.quantity());

            return orderItem;
        });

        when(orderRepository.save(any(Order.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        when(orderMapper.toResponse(any(Order.class), eq(user)))
                .thenReturn(expectedResponse);

        OrderResponse result = orderService.create(request, 10L);

        ArgumentCaptor<Order> orderCaptor =
                ArgumentCaptor.forClass(Order.class);

        verify(orderRepository).save(orderCaptor.capture());

        Order savedOrder = orderCaptor.getValue();

        assertEquals(10L, savedOrder.getUserId());
        assertEquals(OrderStatus.CREATED, savedOrder.getStatus());
        assertEquals(
                new BigDecimal("80.00"),
                savedOrder.getTotalPrice()
        );

        assertEquals(2, savedOrder.getItems().size());
        assertEquals(2, savedOrder.getItems().get(0).getQuantity());
        assertEquals(3, savedOrder.getItems().get(1).getQuantity());

        assertNotSame(
                savedOrder.getItems().get(0),
                savedOrder.getItems().get(1)
        );

        assertSame(expectedResponse, result);

        verify(userLookup).getById(10L);
        verify(itemRepository).findAllById(List.of(1L, 2L));
        verify(orderMapper, times(2))
                .toOrderItem(any(OrderItemRequest.class), any(Item.class));
    }

    @Test
    void create_shouldThrowExceptionWhenItemDoesNotExist() {
        UserDto user = new UserDto(10L, "John", "Doe", "customer@example.com");

        CreateOrderRequest request = new CreateOrderRequest(
                List.of(new OrderItemRequest(999L, 1))
        );

        when(userLookup.getById(10L)).thenReturn(user);

        when(itemRepository.findAllById(List.of(999L)))
                .thenReturn(List.of());

        assertThrows(
                ResourceNotFoundException.class,
                () -> orderService.create(request, 10L)
        );

        verify(userLookup).getById(10L);
        verify(itemRepository).findAllById(List.of(999L));
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void create_shouldThrowExceptionWhenUserServiceIsUnavailable() {
        CreateOrderRequest request = new CreateOrderRequest(
                List.of(new OrderItemRequest(1L, 1))
        );

        when(userLookup.getById(10L))
                .thenThrow(new UserServiceUnavailableException(
                        "User Service is currently unavailable"
                ));

        assertThrows(
                UserServiceUnavailableException.class,
                () -> orderService.create(request, 10L)
        );

        verify(userLookup).getById(10L);
        verifyNoInteractions(itemRepository);
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void create_shouldThrowNotFoundWhenTheUserFromTheTokenDoesNotExist() {
        CreateOrderRequest request = new CreateOrderRequest(
                List.of(new OrderItemRequest(1L, 1))
        );

        when(userLookup.getById(10L))
                .thenThrow(new ResourceNotFoundException("User not found"));

        assertThrows(
                ResourceNotFoundException.class,
                () -> orderService.create(request, 10L)
        );

        verifyNoInteractions(itemRepository);
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void create_shouldRejectATokenWithoutUserId() {
        CreateOrderRequest request = new CreateOrderRequest(
                List.of(new OrderItemRequest(1L, 1))
        );

        assertThrows(
                AccessDeniedException.class,
                () -> orderService.create(request, null)
        );

        verifyNoInteractions(userLookup);
        verifyNoInteractions(itemRepository);
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void create_shouldMergeDuplicateItems() {
        UserDto user = new UserDto(10L, "John", "Doe", "customer@example.com");

        CreateOrderRequest request = new CreateOrderRequest(
                List.of(
                        new OrderItemRequest(1L, 2),
                        new OrderItemRequest(1L, 3)
                )
        );

        Item item = new Item();
        item.setId(1L);
        item.setName("Keyboard");
        item.setPrice(new BigDecimal("25.00"));

        when(userLookup.getById(10L)).thenReturn(user);

        when(itemRepository.findAllById(List.of(1L)))
                .thenReturn(List.of(item));

        when(orderMapper.toOrderItem(any(OrderItemRequest.class), eq(item)))
                .thenAnswer(invocation -> {
                    OrderItemRequest line = invocation.getArgument(0);

                    OrderItem orderItem = new OrderItem();
                    orderItem.setQuantity(line.quantity());

                    return orderItem;
                });

        when(orderRepository.save(any(Order.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        when(orderMapper.toResponse(any(Order.class), eq(user)))
                .thenReturn(mock(OrderResponse.class));

        orderService.create(request, 10L);

        ArgumentCaptor<Order> captor =
                ArgumentCaptor.forClass(Order.class);

        verify(orderRepository).save(captor.capture());

        Order savedOrder = captor.getValue();

        assertEquals(1, savedOrder.getItems().size());
        assertEquals(5, savedOrder.getItems().get(0).getQuantity());
        assertEquals(
                new BigDecimal("125.00"),
                savedOrder.getTotalPrice()
        );

        verify(itemRepository).findAllById(List.of(1L));
        verify(orderMapper, times(1))
                .toOrderItem(any(OrderItemRequest.class), eq(item));
    }

    @Test
    void getById_shouldReturnOrderWithUserProfile() {
        Order order = orderOf(1L, 10L);
        UserDto user = new UserDto(10L, "John", "Doe", "customer@example.com");

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(orderMapper.toResponse(eq(order), ArgumentMatchers.<UserDto>isNull()))
                .thenReturn(responseOf(order));
        when(userLookup.getById(10L)).thenReturn(user);

        OrderResponse result = orderService.getById(1L, ADMIN);

        assertEquals(1L, result.id());
        assertEquals(user, result.user());
        assertTrue(result.userInfoAvailable());

        verify(userLookup).getById(10L);
    }

    @Test
    void getById_shouldThrowExceptionWhenOrderDoesNotExist() {
        Long orderId = 999L;

        when(orderRepository.findById(orderId))
                .thenReturn(Optional.empty());

        assertThrows(
                ResourceNotFoundException.class,
                () -> orderService.getById(orderId, ADMIN)
        );

        verify(orderRepository).findById(orderId);
        verifyNoInteractions(userLookup);
        verifyNoInteractions(orderMapper);
    }

    @Test
    void getByUserId_shouldReturnAPageOfUserOrdersAndResolveTheUserOnce() {
        Long userId = 10L;
        Pageable pageable = PageRequest.of(0, 10);
        Order firstOrder = orderOf(1L, userId);
        Order secondOrder = orderOf(2L, userId);
        UserDto user = new UserDto(userId, "John", "Doe", "customer@example.com");

        when(orderRepository.findByUserId(userId, pageable))
                .thenReturn(new PageImpl<>(List.of(firstOrder, secondOrder), pageable, 2));
        when(orderMapper.toResponse(eq(firstOrder), ArgumentMatchers.<UserDto>isNull()))
                .thenReturn(responseOf(firstOrder));
        when(orderMapper.toResponse(eq(secondOrder), ArgumentMatchers.<UserDto>isNull()))
                .thenReturn(responseOf(secondOrder));
        when(userLookup.getById(userId)).thenReturn(user);

        Page<OrderResponse> result = orderService.getByUserId(userId, pageable);

        assertEquals(2, result.getTotalElements());
        assertEquals(1L, result.getContent().get(0).id());
        assertEquals(2L, result.getContent().get(1).id());
        assertEquals(user, result.getContent().get(0).user());
        assertEquals(user, result.getContent().get(1).user());

        verify(userLookup, times(1)).getById(userId);
    }

    @Test
    void getByUserId_shouldReturnAnEmptyPageWithoutCallingUserService() {
        Pageable pageable = PageRequest.of(0, 10);
        when(orderRepository.findByUserId(99L, pageable)).thenReturn(new PageImpl<>(List.of()));

        Page<OrderResponse> result = orderService.getByUserId(99L, pageable);

        assertTrue(result.isEmpty());
        verifyNoInteractions(userLookup);
    }

    @Test
    void getAll_shouldReturnPagedOrdersWithUserProfiles() {
        Order order = orderOf(1L, 10L);
        UserDto user = new UserDto(10L, "John", "Doe", "customer@example.com");
        Pageable pageable = PageRequest.of(0, 10);

        when(orderRepository.findAll(ArgumentMatchers.<Specification<Order>>any(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(order)));
        when(orderMapper.toResponse(eq(order), ArgumentMatchers.<UserDto>isNull()))
                .thenReturn(responseOf(order));
        when(userLookup.getById(10L)).thenReturn(user);

        Page<OrderResponse> result = orderService.getAll(null, null, List.of(), pageable, ADMIN);

        assertEquals(1, result.getTotalElements());
        assertEquals(user, result.getContent().get(0).user());

        verify(userLookup).getById(10L);
    }

    @Test
    void update_shouldChangeTheStatusOfTheOrder() {
        Order order = orderOf(1L, 10L);
        UserDto user = new UserDto(10L, "John", "Doe", "customer@example.com");

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(userLookup.getById(10L)).thenReturn(user);

        OrderResponse result = serviceWithRealMapper()
                .update(1L, new UpdateOrderRequest(OrderStatus.PAID), ADMIN);

        assertEquals(OrderStatus.PAID, order.getStatus());
        assertEquals(OrderStatus.PAID, result.status());
        assertEquals(1L, result.id());
        verify(orderRepository).flush();
    }

    @Test
    void update_shouldReturnTheUserProfileOfTheUpdatedOrder() {
        Order order = orderOf(1L, 10L);
        UserDto user = new UserDto(10L, "John", "Doe", "customer@example.com");

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(userLookup.getById(10L)).thenReturn(user);

        OrderResponse result = serviceWithRealMapper()
                .update(1L, new UpdateOrderRequest(OrderStatus.PAID), ADMIN);

        assertEquals(user, result.user());
        assertTrue(result.userInfoAvailable());
    }

    @Test
    void update_shouldStillUpdateTheOrderWhenTheUserDoesNotExist() {
        Order order = orderOf(1L, 10L);

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(userLookup.getById(10L)).thenThrow(new ResourceNotFoundException("User not found"));

        OrderResponse result = serviceWithRealMapper()
                .update(1L, new UpdateOrderRequest(OrderStatus.PAID), ADMIN);

        assertEquals(OrderStatus.PAID, order.getStatus());
        assertNull(result.user());
        assertFalse(result.userInfoAvailable());
    }

    @Test
    void delete_shouldDeleteExistingOrder() {
        Long orderId = 1L;

        Order order = new Order();
        order.setId(orderId);

        when(orderRepository.findById(orderId))
                .thenReturn(Optional.of(order));

        orderService.delete(orderId, ADMIN);

        verify(orderRepository).findById(orderId);
        verify(orderRepository).delete(order);
    }

    @Test
    void delete_shouldThrowExceptionWhenOrderDoesNotExist() {
        Long orderId = 999L;

        when(orderRepository.findById(orderId))
                .thenReturn(Optional.empty());

        assertThrows(
                ResourceNotFoundException.class,
                () -> orderService.delete(orderId, ADMIN)
        );

        verify(orderRepository).findById(orderId);
        verify(orderRepository, never()).delete(any(Order.class));
    }

    @Test
    void update_shouldThrowExceptionWhenOrderDoesNotExist() {
        Long orderId = 999L;

        UpdateOrderRequest request = mock(UpdateOrderRequest.class);

        when(orderRepository.findById(orderId))
                .thenReturn(Optional.empty());

        assertThrows(
                ResourceNotFoundException.class,
                () -> orderService.update(orderId, request, ADMIN)
        );

        verify(orderRepository).findById(orderId);
        verifyNoInteractions(orderMapper);
        verifyNoInteractions(userLookup);
    }

    @Test
    void getById_shouldReturnOrderWithoutUserInfoWhenUserServiceIsUnavailable() {
        Order order = orderOf(1L, 10L);

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(orderMapper.toResponse(eq(order), ArgumentMatchers.<UserDto>isNull()))
                .thenReturn(responseOf(order));
        when(userLookup.getById(10L))
                .thenThrow(new UserServiceUnavailableException("User Service is currently unavailable"));

        OrderResponse result = orderService.getById(1L, ADMIN);

        assertEquals(1L, result.id());
        assertNull(result.user());
        assertFalse(result.userInfoAvailable());
    }

    @Test
    void getById_shouldReturnOrderWhenUserDoesNotExist() {
        Order order = orderOf(1L, 10L);

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(orderMapper.toResponse(eq(order), ArgumentMatchers.<UserDto>isNull()))
                .thenReturn(responseOf(order));
        when(userLookup.getById(10L)).thenThrow(new ResourceNotFoundException("User not found"));

        OrderResponse result = orderService.getById(1L, ADMIN);

        assertNull(result.user());
        assertFalse(result.userInfoAvailable());
    }

    @Test
    void create_shouldThrowExceptionWhenSomeItemsDoNotExist() {
        UserDto user = new UserDto(10L, "John", "Doe", "customer@example.com");

        CreateOrderRequest request = new CreateOrderRequest(
                List.of(
                        new OrderItemRequest(1L, 2),
                        new OrderItemRequest(2L, 1)
                )
        );

        Item existingItem = new Item();
        existingItem.setId(1L);
        existingItem.setName("Keyboard");
        existingItem.setPrice(new BigDecimal("25.00"));

        when(userLookup.getById(10L)).thenReturn(user);

        when(itemRepository.findAllById(List.of(1L, 2L)))
                .thenReturn(List.of(existingItem));

        ResourceNotFoundException exception = assertThrows(
                ResourceNotFoundException.class,
                () -> orderService.create(request, 10L)
        );

        assertEquals("Items not found: [2]", exception.getMessage());

        verify(userLookup).getById(10L);
        verify(itemRepository).findAllById(List.of(1L, 2L));
        verifyNoInteractions(orderMapper);
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void handlePaymentCompleted_shouldSetOrderStatusToPaidWhenPaymentSucceeds() {
        Long orderId = 1L;

        Order order = new Order();
        order.setId(orderId);
        order.setUserId(10L);
        order.setTotalPrice(new BigDecimal("150.00"));
        order.setStatus(OrderStatus.CREATED);

        PaymentCompletedEvent event = new PaymentCompletedEvent(
                "payment-1",
                orderId,
                10L,
                "SUCCESS",
                new BigDecimal("150.00")
        );

        when(orderRepository.findById(orderId))
                .thenReturn(Optional.of(order));

        orderService.handlePaymentCompleted(event);

        assertEquals(OrderStatus.PAID, order.getStatus());

        verify(orderRepository).findById(orderId);
        verify(orderRepository).save(order);
    }

    @Test
    void handlePaymentCompleted_shouldSetOrderStatusToPaymentFailedWhenPaymentFails() {
        Long orderId = 2L;

        Order order = new Order();
        order.setId(orderId);
        order.setUserId(10L);
        order.setTotalPrice(new BigDecimal("200.00"));
        order.setStatus(OrderStatus.CREATED);

        PaymentCompletedEvent event = new PaymentCompletedEvent(
                "payment-2",
                orderId,
                10L,
                "FAILED",
                new BigDecimal("200.00")
        );

        when(orderRepository.findById(orderId))
                .thenReturn(Optional.of(order));

        orderService.handlePaymentCompleted(event);

        assertEquals(OrderStatus.PAYMENT_FAILED, order.getStatus());

        verify(orderRepository).findById(orderId);
        verify(orderRepository).save(order);
    }

    @Test
    void handlePaymentCompleted_shouldNotUpdateOrderWhenUserIdDoesNotMatch() {
        Long orderId = 3L;

        Order order = new Order();
        order.setId(orderId);
        order.setUserId(10L);
        order.setTotalPrice(new BigDecimal("150.00"));
        order.setStatus(OrderStatus.CREATED);

        PaymentCompletedEvent event = new PaymentCompletedEvent(
                "payment-3",
                orderId,
                99L,
                "SUCCESS",
                new BigDecimal("150.00")
        );

        when(orderRepository.findById(orderId))
                .thenReturn(Optional.of(order));

        orderService.handlePaymentCompleted(event);

        assertEquals(OrderStatus.CREATED, order.getStatus());

        verify(orderRepository).findById(orderId);
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void handlePaymentCompleted_shouldNotUpdateOrderWhenPaymentAmountDoesNotMatch() {
        Long orderId = 4L;

        Order order = new Order();
        order.setId(orderId);
        order.setUserId(10L);
        order.setTotalPrice(new BigDecimal("150.00"));
        order.setStatus(OrderStatus.CREATED);

        PaymentCompletedEvent event = new PaymentCompletedEvent(
                "payment-4",
                orderId,
                10L,
                "SUCCESS",
                new BigDecimal("100.00")
        );

        when(orderRepository.findById(orderId))
                .thenReturn(Optional.of(order));

        orderService.handlePaymentCompleted(event);

        assertEquals(OrderStatus.CREATED, order.getStatus());

        verify(orderRepository).findById(orderId);
        verify(orderRepository, never()).save(any(Order.class));
    }

    private OrderService serviceWithRealMapper() {
        return new OrderService(orderRepository, Mappers.getMapper(OrderMapper.class), itemRepository,
                userLookup, transactionManager);
    }

    private OrderResponse responseOf(Order order) {
        return new OrderResponse(order.getId(), order.getUserId(), order.getStatus(),
                BigDecimal.ZERO, null, null, List.of(), null, false);
    }

    private Order orderOf(Long orderId, Long userId) {
        Order order = new Order();
        order.setId(orderId);
        order.setUserId(userId);
        return order;
    }

    @Test
    void getById_shouldReturnOrderToItsOwner() {
        Order order = orderOf(1L, 10L);
        UserDto user = new UserDto(10L, "John", "Doe", "customer@example.com");

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(orderMapper.toResponse(eq(order), ArgumentMatchers.<UserDto>isNull()))
                .thenReturn(responseOf(order));
        when(userLookup.getById(10L)).thenReturn(user);

        assertEquals(user, orderService.getById(1L, OWNER).user());
    }

    @Test
    void getById_shouldDenyAccessToForeignOrder() {
        when(orderRepository.findById(1L)).thenReturn(Optional.of(orderOf(1L, 10L)));

        assertThrows(AccessDeniedException.class, () -> orderService.getById(1L, STRANGER));

        verifyNoInteractions(userLookup);
        verifyNoInteractions(orderMapper);
    }

    @Test
    void update_shouldDenyAccessToForeignOrder() {
        UpdateOrderRequest request = mock(UpdateOrderRequest.class);
        when(orderRepository.findById(1L)).thenReturn(Optional.of(orderOf(1L, 10L)));

        assertThrows(AccessDeniedException.class, () -> orderService.update(1L, request, STRANGER));

        verifyNoInteractions(orderMapper);
        verifyNoInteractions(userLookup);
    }

    @Test
    void update_shouldRejectStatusChangeByRegularUserEvenForOwnOrder() {
        when(orderRepository.findById(1L)).thenReturn(Optional.of(orderOf(1L, 10L)));

        assertThrows(AccessDeniedException.class,
                () -> orderService.update(1L, new UpdateOrderRequest(OrderStatus.PAID), OWNER));

        verify(orderMapper, never()).updateEntity(any(UpdateOrderRequest.class), any(Order.class));
        verifyNoInteractions(userLookup);
    }

    @Test
    void update_shouldRejectTransitionOutOfAFinalStatus() {
        Order order = orderOf(1L, 10L);
        order.setStatus(OrderStatus.SHIPPED);
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        assertThrows(InvalidOrderStatusTransitionException.class,
                () -> orderService.update(1L, new UpdateOrderRequest(OrderStatus.CREATED), ADMIN));

        verify(orderMapper, never()).updateEntity(any(UpdateOrderRequest.class), any(Order.class));
        verifyNoInteractions(userLookup);
    }

    @Test
    void update_shouldRejectSettingTheSameStatus() {
        when(orderRepository.findById(1L)).thenReturn(Optional.of(orderOf(1L, 10L)));

        assertThrows(InvalidOrderStatusTransitionException.class,
                () -> orderService.update(1L, new UpdateOrderRequest(OrderStatus.CREATED), ADMIN));

        verify(orderMapper, never()).updateEntity(any(UpdateOrderRequest.class), any(Order.class));
    }

    @Test
    void update_shouldShipAPaidOrder() {
        Order order = orderOf(1L, 10L);
        order.setStatus(OrderStatus.PAID);
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        OrderResponse result = serviceWithRealMapper()
                .update(1L, new UpdateOrderRequest(OrderStatus.SHIPPED), ADMIN);

        assertEquals(OrderStatus.SHIPPED, order.getStatus());
        assertEquals(OrderStatus.SHIPPED, result.status());
    }

    @Test
    void delete_shouldDenyAccessToForeignOrder() {
        when(orderRepository.findById(1L)).thenReturn(Optional.of(orderOf(1L, 10L)));

        assertThrows(AccessDeniedException.class, () -> orderService.delete(1L, STRANGER));

        verify(orderRepository, never()).delete(any(Order.class));
    }

    @Test
    void delete_shouldAllowOwner() {
        Order order = orderOf(1L, 10L);
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        orderService.delete(1L, OWNER);

        verify(orderRepository).delete(order);
    }

    @Test
    void delete_shouldAllowAdminToDeleteAnyOrder() {
        Order order = orderOf(1L, 10L);
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        orderService.delete(1L, ADMIN);

        verify(orderRepository).delete(order);
    }

    @Test
    void getAll_shouldRestrictRegularUserToOwnOrders() {
        Pageable pageable = PageRequest.of(0, 10);
        when(orderRepository.findAll(ArgumentMatchers.<Specification<Order>>any(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of()));

        orderService.getAll(null, null, List.of(), pageable, OWNER);

        ArgumentCaptor<Specification<Order>> captor = ArgumentCaptor.forClass(Specification.class);
        verify(orderRepository).findAll(captor.capture(), eq(pageable));

        Root<Order> root = mock(Root.class);
        CriteriaQuery<?> query = mock(CriteriaQuery.class);
        CriteriaBuilder builder = mock(CriteriaBuilder.class);
        Path<Object> userIdPath = mock(Path.class);
        when(root.get("userId")).thenReturn(userIdPath);

        captor.getValue().toPredicate(root, query, builder);

        verify(builder).equal(userIdPath, 10L);
    }

    @Test
    void getAll_shouldNotRestrictAdmin() {
        Pageable pageable = PageRequest.of(0, 10);
        when(orderRepository.findAll(ArgumentMatchers.<Specification<Order>>any(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of()));

        orderService.getAll(null, null, List.of(), pageable, ADMIN);

        ArgumentCaptor<Specification<Order>> captor = ArgumentCaptor.forClass(Specification.class);
        verify(orderRepository).findAll(captor.capture(), eq(pageable));

        Root<Order> root = mock(Root.class);
        CriteriaQuery<?> query = mock(CriteriaQuery.class);
        CriteriaBuilder builder = mock(CriteriaBuilder.class);

        captor.getValue().toPredicate(root, query, builder);

        verifyNoInteractions(root);
        verifyNoInteractions(builder);
    }
}
