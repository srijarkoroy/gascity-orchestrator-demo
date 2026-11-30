package com.example.orderservice.service;

import com.example.orderservice.dto.CreateProductRequest;
import com.example.orderservice.dto.ProductResponse;
import com.example.orderservice.dto.ReserveStockRequest;

public interface ProductService {

    ProductResponse createProduct(CreateProductRequest request);

    ProductResponse getProduct(String sku);

    ProductResponse reserveStock(String sku, ReserveStockRequest request);
}
