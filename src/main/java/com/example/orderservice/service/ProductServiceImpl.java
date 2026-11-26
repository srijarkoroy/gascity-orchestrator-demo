package com.example.orderservice.service;

import java.sql.SQLException;
import java.util.Locale;

import com.example.orderservice.domain.Product;
import com.example.orderservice.dto.CreateProductRequest;
import com.example.orderservice.dto.ProductResponse;
import com.example.orderservice.dto.ReserveStockRequest;
import com.example.orderservice.exception.DuplicateSkuException;
import com.example.orderservice.exception.InsufficientStockException;
import com.example.orderservice.exception.ProductNotFoundException;
import com.example.orderservice.repository.ProductRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductServiceImpl implements ProductService {

    private final ProductRepository productRepository;

    public ProductServiceImpl(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    @Override
    @Transactional
    public ProductResponse createProduct(CreateProductRequest request) {
        if (productRepository.existsBySku(request.sku())) {
            throw new DuplicateSkuException(request.sku());
        }
        Product product = new Product(
                request.sku(), request.name(), request.price(), request.availableStock());
        try {
            return toResponse(productRepository.saveAndFlush(product));
        } catch (DataIntegrityViolationException exception) {
            if (isSkuUniqueViolation(exception)) {
                throw new DuplicateSkuException(request.sku(), exception);
            }
            throw exception;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public ProductResponse getProduct(String sku) {
        return toResponse(productRepository.findBySku(sku)
                .orElseThrow(() -> new ProductNotFoundException(sku)));
    }

    @Override
    @Transactional
    public ProductResponse reserveStock(String sku, ReserveStockRequest request) {
        Product product = productRepository.findBySkuForUpdate(sku)
                .orElseThrow(() -> new ProductNotFoundException(sku));
        if (request.quantity() > product.getAvailableStock()) {
            throw new InsufficientStockException(sku);
        }
        product.setAvailableStock(product.getAvailableStock() - request.quantity());
        return toResponse(product);
    }

    private static ProductResponse toResponse(Product product) {
        return new ProductResponse(product.getSku(), product.getName(),
                product.getPrice(), product.getAvailableStock());
    }

    private static boolean isSkuUniqueViolation(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException
                    && "23505".equals(sqlException.getSQLState())
                    && sqlException.getMessage() != null
                    && sqlException.getMessage().toUpperCase(Locale.ROOT).contains("UK_PRODUCTS_SKU")) {
                return true;
            }
        }
        return false;
    }
}
