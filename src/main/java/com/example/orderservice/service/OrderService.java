package com.example.orderservice.service;

import com.example.orderservice.dto.CreateOrderRequest;
import com.example.orderservice.dto.OrderResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public interface OrderService {
    OrderResponse createOrder(@NotNull @Valid CreateOrderRequest request);

    OrderResponse getOrder(@NotNull @Positive Long id);
}
