package com.example.orderservice.service;

import com.example.orderservice.domain.Product;
import com.example.orderservice.dto.CreateProductRequest;
import com.example.orderservice.dto.ProductResponse;
import com.example.orderservice.dto.ReserveStockRequest;
import com.example.orderservice.exception.DuplicateSkuException;
import com.example.orderservice.exception.InsufficientStockException;
import com.example.orderservice.exception.ProductNotFoundException;
import com.example.orderservice.repository.ProductRepository;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductServiceImplTest {

    @Mock
    private ProductRepository repository;

    private ProductServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ProductServiceImpl(repository);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 10, Integer.MAX_VALUE})
    void createsProductWithoutNormalizingItsValues(int stock) {
        CreateProductRequest request =
                new CreateProductRequest("aBC._-1", " Widget ", new BigDecimal("12.50"), stock);
        when(repository.saveAndFlush(any(Product.class))).thenAnswer(call -> call.getArgument(0));

        ProductResponse response = service.createProduct(request);

        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(repository).existsBySku(request.sku());
        verify(repository).saveAndFlush(captor.capture());
        Product saved = captor.getValue();
        assertThat(saved.getId()).isNull();
        assertThat(saved.getSku()).isEqualTo(request.sku());
        assertThat(saved.getName()).isEqualTo(request.name());
        assertThat(saved.getPrice()).isEqualByComparingTo(request.price());
        assertThat(saved.getAvailableStock()).isEqualTo(stock);
        assertResponse(response, request.sku(), request.name(), request.price(), stock);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void mapsTheEntityReturnedBySaveAndFlush() {
        CreateProductRequest request = request();
        when(repository.saveAndFlush(any(Product.class)))
                .thenReturn(new Product(request.sku(), request.name(), new BigDecimal("12.50"), 7));

        assertResponse(service.createProduct(request), "SKU-001", "Widget", new BigDecimal("12.50"), 7);
        verify(repository).existsBySku("SKU-001");
        verify(repository).saveAndFlush(any(Product.class));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void rejectsExistingSkuWithoutInsertingOrReplaying() {
        when(repository.existsBySku("SKU-001")).thenReturn(true);

        assertThatThrownBy(() -> service.createProduct(request()))
                .isInstanceOf(DuplicateSkuException.class)
                .hasMessage("Product with SKU 'SKU-001' already exists.");

        verify(repository).existsBySku("SKU-001");
        verifyNoMoreInteractions(repository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UK_PRODUCTS_SKU", "uk_products_sku_INDEX_9"})
    void translatesOnlyTheSkuUniqueConstraintRaceAndRetainsOriginalCause(String constraint) {
        SQLException sql = new SQLException("Unique index violation: " + constraint, "23505");
        DataIntegrityViolationException failure =
                new DataIntegrityViolationException("flush failed", new RuntimeException("wrapped", sql));
        when(repository.saveAndFlush(any(Product.class))).thenThrow(failure);

        assertThatThrownBy(() -> service.createProduct(request()))
                .isInstanceOf(DuplicateSkuException.class)
                .hasMessage("Product with SKU 'SKU-001' already exists.")
                .hasCause(failure);

        verify(repository).existsBySku("SKU-001");
        verify(repository).saveAndFlush(any(Product.class));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void propagatesUniqueViolationForAnUnrelatedConstraint() {
        assertUntranslated(new SQLException("Unique index UK_PRODUCTS_NAME", "23505"));
    }

    @Test
    void propagatesNonUniqueIntegrityViolationEvenWithSkuConstraintInDiagnostics() {
        assertUntranslated(new SQLException("UK_PRODUCTS_SKU not null failure", "23502"));
    }

    @Test
    void doesNotIdentifyDuplicateSkuByAnArbitraryMessage() {
        assertUntranslated(new RuntimeException("duplicate UK_PRODUCTS_SKU"));
    }

    @Test
    void retrievesPersistedProductWithoutMutation() {
        Product product = product(10);
        when(repository.findBySku("SKU-001")).thenReturn(Optional.of(product));

        assertResponse(service.getProduct("SKU-001"), "SKU-001", "Widget", new BigDecimal("12.50"), 10);
        assertThat(product.getAvailableStock()).isEqualTo(10);
        verify(repository).findBySku("SKU-001");
        verifyNoMoreInteractions(repository);
    }

    @Test
    void reportsMissingProductOnRetrieval() {
        when(repository.findBySku("MISSING")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getProduct("MISSING"))
                .isInstanceOf(ProductNotFoundException.class)
                .hasMessage("Product with SKU 'MISSING' was not found.");

        verify(repository).findBySku("MISSING");
        verifyNoMoreInteractions(repository);
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 10})
    void reservesUsingLockedEntityAndDirtyChecking(int quantity) {
        Product product = product(10);
        when(repository.findBySkuForUpdate("SKU-001")).thenReturn(Optional.of(product));

        ProductResponse response = service.reserveStock("SKU-001", new ReserveStockRequest(quantity));

        assertResponse(response, "SKU-001", "Widget", new BigDecimal("12.50"), 10 - quantity);
        assertThat(product.getAvailableStock()).isEqualTo(10 - quantity);
        verify(repository).findBySkuForUpdate("SKU-001");
        verifyNoMoreInteractions(repository);
    }

    @Test
    void reservesTheLargestRepresentableStockWithoutOverflow() {
        Product product = product(Integer.MAX_VALUE);
        when(repository.findBySkuForUpdate("SKU-001")).thenReturn(Optional.of(product));

        assertThat(service.reserveStock("SKU-001", new ReserveStockRequest(Integer.MAX_VALUE))
                .availableStock()).isZero();
        assertThat(product.getAvailableStock()).isZero();
        verify(repository).findBySkuForUpdate("SKU-001");
        verifyNoMoreInteractions(repository);
    }

    @Test
    void repeatedReservationsDecrementAgain() {
        Product product = product(10);
        when(repository.findBySkuForUpdate("SKU-001")).thenReturn(Optional.of(product));

        assertThat(service.reserveStock("SKU-001", new ReserveStockRequest(3)).availableStock()).isEqualTo(7);
        assertThat(service.reserveStock("SKU-001", new ReserveStockRequest(3)).availableStock()).isEqualTo(4);
        assertThat(product.getAvailableStock()).isEqualTo(4);
        verify(repository, org.mockito.Mockito.times(2)).findBySkuForUpdate("SKU-001");
        verifyNoMoreInteractions(repository);
    }

    @Test
    void reportsMissingProductBeforeCheckingStock() {
        when(repository.findBySkuForUpdate("MISSING")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.reserveStock("MISSING", new ReserveStockRequest(1)))
                .isInstanceOf(ProductNotFoundException.class)
                .hasMessage("Product with SKU 'MISSING' was not found.");

        verify(repository).findBySkuForUpdate("MISSING");
        verifyNoMoreInteractions(repository);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void rejectsInsufficientStockWithoutMutation(int stock) {
        Product product = product(stock);
        when(repository.findBySkuForUpdate("SKU-001")).thenReturn(Optional.of(product));

        assertThatThrownBy(() -> service.reserveStock("SKU-001", new ReserveStockRequest(3)))
                .isInstanceOf(InsufficientStockException.class)
                .hasMessage("Insufficient stock for product with SKU 'SKU-001'.");

        assertThat(product.getAvailableStock()).isEqualTo(stock);
        verify(repository).findBySkuForUpdate("SKU-001");
        verifyNoMoreInteractions(repository);
    }

    @Test
    void propagatesUnexpectedLockFailureWithoutCallingItInsufficientStock() {
        RuntimeException failure = new RuntimeException("lock timeout");
        when(repository.findBySkuForUpdate("SKU-001")).thenThrow(failure);

        assertThatThrownBy(() -> service.reserveStock("SKU-001", new ReserveStockRequest(1)))
                .isSameAs(failure);
        verify(repository).findBySkuForUpdate("SKU-001");
        verifyNoMoreInteractions(repository);
    }

    private void assertUntranslated(Throwable cause) {
        DataIntegrityViolationException failure = new DataIntegrityViolationException("flush failed", cause);
        when(repository.saveAndFlush(any(Product.class))).thenThrow(failure);

        assertThatThrownBy(() -> service.createProduct(request())).isSameAs(failure);
        verify(repository).existsBySku("SKU-001");
        verify(repository).saveAndFlush(any(Product.class));
        verifyNoMoreInteractions(repository);
    }

    private static CreateProductRequest request() {
        return new CreateProductRequest("SKU-001", "Widget", new BigDecimal("12.50"), 10);
    }

    private static Product product(int stock) {
        return new Product("SKU-001", "Widget", new BigDecimal("12.50"), stock);
    }

    private static void assertResponse(
            ProductResponse response, String sku, String name, BigDecimal price, int stock) {
        assertThat(response.sku()).isEqualTo(sku);
        assertThat(response.name()).isEqualTo(name);
        assertThat(response.price()).isEqualByComparingTo(price);
        assertThat(response.availableStock()).isEqualTo(stock);
    }
}
