package com.example.orderservice.exception;

public class InsufficientStockException extends RuntimeException {

    public InsufficientStockException(String sku) {
        super("Insufficient stock for product with SKU '" + sku + "'.");
    }
}
