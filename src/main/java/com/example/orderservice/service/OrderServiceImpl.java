package com.example.orderservice.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import com.example.orderservice.domain.CustomerOrder;
import com.example.orderservice.domain.OrderItem;
import com.example.orderservice.dto.CreateOrderRequest;
import com.example.orderservice.dto.OrderItemResponse;
import com.example.orderservice.dto.OrderResponse;
import com.example.orderservice.exception.InvalidOrderException;
import com.example.orderservice.exception.OrderNotFoundException;
import com.example.orderservice.repository.OrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

@Service
@Validated
public class OrderServiceImpl implements OrderService {
    private static final BigDecimal MAX_TOTAL = new BigDecimal("99999999999999999.99");

    private final OrderRepository orderRepository;

    public OrderServiceImpl(OrderRepository orderRepository) {
        this.orderRepository = orderRepository;
    }

    @Override
    @Transactional
    public OrderResponse createOrder(CreateOrderRequest request) {
        BigDecimal total = request.items().stream()
                .map(item -> item.unitPrice().multiply(BigDecimal.valueOf(item.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.UNNECESSARY);
        if (total.compareTo(MAX_TOTAL) > 0) {
            throw new InvalidOrderException("Calculated totalAmount exceeds the supported maximum");
        }
        List<OrderItem> items = request.items().stream()
                .map(item -> new OrderItem(item.productId(), item.quantity(),
                        item.unitPrice().setScale(2, RoundingMode.UNNECESSARY)))
                .toList();
        CustomerOrder order = new CustomerOrder(request.customerEmail(), total, items);
        return toResponse(orderRepository.saveAndFlush(order));
    }

    @Override
    @Transactional(readOnly = true)
    public OrderResponse getOrder(Long id) {
        return toResponse(orderRepository.findById(id)
                .orElseThrow(() -> new OrderNotFoundException(id)));
    }

    private OrderResponse toResponse(CustomerOrder order) {
        List<OrderItemResponse> items = order.getItems().stream()
                .map(item -> new OrderItemResponse(
                        item.getProductId(), item.getQuantity(), item.getUnitPrice()))
                .toList();
        return new OrderResponse(order.getId(), order.getCustomerEmail(), items, order.getTotalAmount());
    }
}
