package com.example.orderservice.dto;

import java.math.BigDecimal;

public record ProductResponse(
        String sku,
        String name,
        BigDecimal price,
        int availableStock
) {}
