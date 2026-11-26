package com.example.orderservice.controller;

import com.example.orderservice.dto.CreateOrderRequest;
import com.example.orderservice.exception.GlobalExceptionHandler;
import com.example.orderservice.service.OrderService;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(OrderController.class)
@ContextConfiguration(classes = {OrderController.class, GlobalExceptionHandler.class})
class OrderControllerErrorTest {

    private static final String PATH = "/api/v1/orders";
    private static final String VALID_BODY = """
            {"customerEmail":"customer@example.com","items":[
              {"productId":1,"quantity":2,"unitPrice":12.50}
            ]}
            """;

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private OrderService service;

    @Test
    void mapsPersistenceIntegrityFailureToConflictWithoutLeakingInternals() throws Exception {
        String internal = "SQL INSERT customer_orders failed: constraint private_constraint_name";
        when(service.createOrder(any(CreateOrderRequest.class)))
                .thenThrow(new DataIntegrityViolationException(internal));

        var result = mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Conflict"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.detail").value(
                        "Order could not be persisted due to a data integrity conflict"))
                .andExpect(jsonPath("$.instance").value(PATH))
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .doesNotContain(internal, "SQL", "private_constraint_name", "stackTrace");
        verify(service).createOrder(any(CreateOrderRequest.class));
        verifyNoMoreInteractions(service);
    }

    @ParameterizedTest
    @MethodSource("unexpectedFailureMethods")
    void mapsUnexpectedFailuresToGenericInternalServerError(String method) throws Exception {
        String internal = "secret database connection failure";
        String path = method.equals("POST") ? PATH : PATH + "/42";
        if (method.equals("POST")) {
            when(service.createOrder(any(CreateOrderRequest.class))).thenThrow(new RuntimeException(internal));
        } else {
            when(service.getOrder(42L)).thenThrow(new RuntimeException(internal));
        }
        var request = method.equals("POST")
                ? post(path).contentType(MediaType.APPLICATION_JSON).content(VALID_BODY)
                : get(path);

        var result = mvc.perform(request)
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Internal Server Error"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.detail").value("An unexpected error occurred"))
                .andExpect(jsonPath("$.instance").value(path))
                .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain(internal, "stackTrace");
        if (method.equals("POST")) {
            verify(service).createOrder(any(CreateOrderRequest.class));
        } else {
            verify(service).getOrder(42L);
        }
        verifyNoMoreInteractions(service);
    }

    static Stream<String> unexpectedFailureMethods() {
        return Stream.of("POST", "GET");
    }

    @Test
    void invalidBodyIsRejectedBeforeCallingService() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY.replace("\"quantity\":2", "\"quantity\":0")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("Request validation failed"))
                .andExpect(jsonPath("$.instance").value(PATH))
                .andExpect(jsonPath("$.errors[0].field").value("items[0].quantity"))
                .andExpect(jsonPath("$.errors[0].message").isNotEmpty());

        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @MethodSource("invalidPaths")
    void invalidPathIsRejectedBeforeCallingService(String id, String detail, boolean validation) throws Exception {
        String path = PATH + "/" + id;
        var result = mvc.perform(get(path))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value(detail))
                .andExpect(jsonPath("$.instance").value(path));
        if (validation) {
            result.andExpect(jsonPath("$.errors[0].field").value("id"))
                    .andExpect(jsonPath("$.errors[0].message").isNotEmpty());
        }

        verifyNoInteractions(service);
    }

    static Stream<Arguments> invalidPaths() {
        return Stream.of(
                Arguments.of("0", "Request validation failed", true),
                Arguments.of("-1", "Request validation failed", true),
                Arguments.of("text", "Invalid request parameter", false),
                Arguments.of("9223372036854775808", "Invalid request parameter", false));
    }
}
