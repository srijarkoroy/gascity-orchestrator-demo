package com.example.orderservice.dto;

import java.math.BigDecimal;
import java.util.List;

public record OrderResponse(
        Long id, String customerEmail, List<OrderItemResponse> items, BigDecimal totalAmount) {
    public OrderResponse {
        items = List.copyOf(items);
    }
}
