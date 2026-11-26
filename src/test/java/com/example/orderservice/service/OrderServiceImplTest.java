package com.example.orderservice.service;

import com.example.orderservice.domain.CustomerOrder;
import com.example.orderservice.domain.OrderItem;
import com.example.orderservice.dto.CreateOrderRequest;
import com.example.orderservice.dto.OrderItemRequest;
import com.example.orderservice.dto.OrderResponse;
import com.example.orderservice.exception.InvalidOrderException;
import com.example.orderservice.exception.OrderNotFoundException;
import com.example.orderservice.repository.OrderRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceImplTest {

    @Mock
    private OrderRepository repository;

    private OrderServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new OrderServiceImpl(repository);
    }

    @Test
    void createsAggregateAndMapsTheRepositoryReturnedOrder() {
        CreateOrderRequest request = request(
                item(101L, 2, "12.50"), item(202L, 1, "3.25"));
        CustomerOrder persisted = order(73L, "Customer@Example.com", "28.25",
                new OrderItem(101L, 2, new BigDecimal("12.50")),
                new OrderItem(202L, 1, new BigDecimal("3.25")));
        when(repository.saveAndFlush(any(CustomerOrder.class))).thenReturn(persisted);

        OrderResponse response = service.createOrder(request);

        ArgumentCaptor<CustomerOrder> captor = ArgumentCaptor.forClass(CustomerOrder.class);
        verify(repository).saveAndFlush(captor.capture());
        CustomerOrder saved = captor.getValue();
        assertThat(saved.getCustomerEmail()).isEqualTo("Customer@Example.com");
        assertThat(saved.getTotalAmount()).isEqualByComparingTo("28.25");
        assertThat(saved.getItems()).hasSize(2);
        assertItem(saved.getItems().get(0), saved, 101L, 2, "12.50");
        assertItem(saved.getItems().get(1), saved, 202L, 1, "3.25");
        assertThat(response.id()).isEqualTo(73L);
        assertThat(response.customerEmail()).isEqualTo("Customer@Example.com");
        assertThat(response.totalAmount()).isEqualByComparingTo("28.25");
        assertThat(response.items()).hasSize(2);
        assertThat(response.items().get(0).productId()).isEqualTo(101L);
        assertThat(response.items().get(0).quantity()).isEqualTo(2);
        assertThat(response.items().get(0).unitPrice()).isEqualByComparingTo("12.50");
        assertThat(response.items().get(1).productId()).isEqualTo(202L);
        assertThat(response.items().get(1).quantity()).isEqualTo(1);
        assertThat(response.items().get(1).unitPrice()).isEqualByComparingTo("3.25");
        assertThatThrownBy(() -> response.items().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(saved).isNotSameAs(persisted);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void calculatesDecimalsExactlyAndNormalizesScale() {
        returnSavedOrder();

        OrderResponse response = service.createOrder(request(item(1L, 3, "0.1")));

        assertThat(response.totalAmount()).isEqualByComparingTo("0.30");
        assertThat(response.totalAmount().scale()).isEqualTo(2);
        assertThat(response.items().getFirst().unitPrice()).isEqualTo(new BigDecimal("0.10"));
        verify(repository).saveAndFlush(any(CustomerOrder.class));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void preservesDuplicateProductsAsSeparateOrderedLines() {
        returnSavedOrder();

        OrderResponse response = service.createOrder(request(
                item(7L, 2, "1.25"), item(3L, 1, "0.50"), item(7L, 3, "2.00")));

        assertThat(response.items()).extracting(line -> line.productId())
                .containsExactly(7L, 3L, 7L);
        assertThat(response.items()).extracting(line -> line.quantity())
                .containsExactly(2, 1, 3);
        assertThat(response.totalAmount()).isEqualByComparingTo("9.00");
        verify(repository).saveAndFlush(any(CustomerOrder.class));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void rejectsAnAggregateTotalAboveTheDatabaseMaximumBeforeSaving() {
        CreateOrderRequest request = request(item(1L, Integer.MAX_VALUE, "999999999999.99"));

        assertThatThrownBy(() -> service.createOrder(request))
                .isExactlyInstanceOf(InvalidOrderException.class)
                .hasMessage("Calculated totalAmount exceeds the supported maximum");

        verifyNoInteractions(repository);
    }

    @Test
    void acceptsTheExactMaximumRepresentableTotal() {
        returnSavedOrder();
        CreateOrderRequest request = request(
                item(1L, 100000, "999999999999.99"), item(2L, 1, "999.99"));

        OrderResponse response = service.createOrder(request);

        assertThat(response.totalAmount()).isEqualByComparingTo("99999999999999999.99");
        verify(repository).saveAndFlush(any(CustomerOrder.class));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void rejectsOneCentAboveTheMaximumWithoutRoundingOrSaving() {
        CreateOrderRequest request = request(
                item(1L, 100000, "999999999999.99"), item(2L, 1, "1000.00"));

        assertThatThrownBy(() -> service.createOrder(request))
                .isExactlyInstanceOf(InvalidOrderException.class)
                .hasMessage("Calculated totalAmount exceeds the supported maximum");

        verifyNoInteractions(repository);
    }

    @Test
    void retrievesAndMapsAnExistingOrderWithoutWriting() {
        CustomerOrder persisted = order(42L, "customer@example.com", "7.50",
                new OrderItem(19L, 3, new BigDecimal("2.50")));
        when(repository.findById(42L)).thenReturn(Optional.of(persisted));

        OrderResponse response = service.getOrder(42L);

        assertThat(response.id()).isEqualTo(42L);
        assertThat(response.customerEmail()).isEqualTo("customer@example.com");
        assertThat(response.totalAmount()).isEqualByComparingTo("7.50");
        assertThat(response.items()).hasSize(1);
        assertThat(response.items().getFirst().productId()).isEqualTo(19L);
        assertThat(response.items().getFirst().quantity()).isEqualTo(3);
        assertThat(response.items().getFirst().unitPrice()).isEqualByComparingTo("2.50");
        assertThatThrownBy(() -> response.items().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(persisted.getItems()).hasSize(1);
        verify(repository).findById(42L);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void reportsAMissingOrderWithoutWriting() {
        when(repository.findById(42L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getOrder(42L))
                .isExactlyInstanceOf(OrderNotFoundException.class)
                .hasMessage("Order 42 not found");

        verify(repository).findById(42L);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void propagatesPersistenceIntegrityFailures() {
        DataIntegrityViolationException failure = new DataIntegrityViolationException("internal constraint");
        when(repository.saveAndFlush(any(CustomerOrder.class))).thenThrow(failure);

        assertThatThrownBy(() -> service.createOrder(request(item(1L, 1, "1.00"))))
                .isSameAs(failure);

        verify(repository).saveAndFlush(any(CustomerOrder.class));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void propagatesUnexpectedPersistenceFailures() {
        RuntimeException failure = new RuntimeException("internal failure");
        when(repository.saveAndFlush(any(CustomerOrder.class))).thenThrow(failure);

        assertThatThrownBy(() -> service.createOrder(request(item(1L, 1, "1.00"))))
                .isSameAs(failure);

        verify(repository).saveAndFlush(any(CustomerOrder.class));
        verifyNoMoreInteractions(repository);
    }

    private void returnSavedOrder() {
        when(repository.saveAndFlush(any(CustomerOrder.class))).thenAnswer(invocation -> {
            CustomerOrder saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 81L);
            return saved;
        });
    }

    private static CreateOrderRequest request(OrderItemRequest... items) {
        return new CreateOrderRequest("Customer@Example.com", List.of(items));
    }

    private static OrderItemRequest item(Long productId, Integer quantity, String price) {
        return new OrderItemRequest(productId, quantity, new BigDecimal(price));
    }

    private static CustomerOrder order(Long id, String email, String total, OrderItem... items) {
        CustomerOrder order = new CustomerOrder(email, new BigDecimal(total), List.of(items));
        ReflectionTestUtils.setField(order, "id", id);
        return order;
    }

    private static void assertItem(OrderItem item, CustomerOrder order,
                                   Long productId, Integer quantity, String price) {
        assertThat(item.getProductId()).isEqualTo(productId);
        assertThat(item.getQuantity()).isEqualTo(quantity);
        assertThat(item.getUnitPrice()).isEqualByComparingTo(price);
        assertThat(item.getOrder()).isSameAs(order);
    }
}
