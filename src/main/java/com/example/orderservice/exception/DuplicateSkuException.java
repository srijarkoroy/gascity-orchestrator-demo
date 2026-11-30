package com.example.orderservice.exception;

public class DuplicateSkuException extends RuntimeException {

    public DuplicateSkuException(String sku) {
        super("Product with SKU '" + sku + "' already exists.");
    }

    public DuplicateSkuException(String sku, Throwable cause) {
        super("Product with SKU '" + sku + "' already exists.", cause);
    }
}
