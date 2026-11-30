package com.example.orderservice.domain;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "products", uniqueConstraints =
        @UniqueConstraint(name = "uk_products_sku", columnNames = "sku"))
public class Product {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64, updatable = false)
    private String sku;

    @Column(nullable = false, length = 255, updatable = false)
    private String name;

    @Column(nullable = false, precision = 19, scale = 2, updatable = false)
    private BigDecimal price;

    @Column(name = "available_stock", nullable = false)
    private int availableStock;

    protected Product() {}

    public Product(String sku, String name, BigDecimal price, int availableStock) {
        this.sku = sku;
        this.name = name;
        this.price = price;
        this.availableStock = availableStock;
    }

    public Long getId() {
        return id;
    }

    public String getSku() {
        return sku;
    }

    public String getName() {
        return name;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public int getAvailableStock() {
        return availableStock;
    }

    public void setAvailableStock(int availableStock) {
        this.availableStock = availableStock;
    }
}
