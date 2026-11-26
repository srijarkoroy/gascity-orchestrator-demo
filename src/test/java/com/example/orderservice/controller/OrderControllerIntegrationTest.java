package com.example.orderservice.controller;

import com.example.order_service.OrderServiceApplication;
import com.example.orderservice.dto.CreateOrderRequest;
import com.example.orderservice.dto.OrderItemRequest;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.service.OrderService;
import com.jayway.jsonpath.JsonPath;
import jakarta.validation.ConstraintViolationException;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = OrderServiceApplication.class)
@AutoConfigureMockMvc
class OrderControllerIntegrationTest {

    private static final String PATH = "/api/v1/orders";
    private static final String VALID_BODY = """
            {"customerEmail":"Customer@Example.com","items":[
              {"productId":101,"quantity":2,"unitPrice":12.50},
              {"productId":202,"quantity":1,"unitPrice":3.25}
            ]}
            """;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private OrderRepository repository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private OrderService service;

    @BeforeEach
    void clearOrders() {
        repository.deleteAll();
    }

    @Test
    void createsCommitsAndRetrievesAnOrderWithPersistedChildren() throws Exception {
        MvcResult created = create(VALID_BODY, null);
        long id = id(created);
        String location = PATH + "/" + id;
        assertThat(created.getResponse().getHeader("Location")).isEqualTo(location);
        assertOrder(created, id, "28.25", List.of(101L, 202L), List.of(2, 1),
                List.of("12.50", "3.25"));

        MvcResult retrieved = mvc.perform(get(location))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn();
        assertOrder(retrieved, id, "28.25", List.of(101L, 202L), List.of(2, 1),
                List.of("12.50", "3.25"));
        assertThat(repository.count()).isEqualTo(1);
        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            var persisted = repository.findById(id).orElseThrow();
            assertThat(persisted.getCustomerEmail()).isEqualTo("Customer@Example.com");
            assertThat(persisted.getTotalAmount()).isEqualByComparingTo("28.25");
            assertThat(persisted.getItems()).hasSize(2);
            assertThat(persisted.getItems()).extracting(item -> item.getProductId())
                    .containsExactly(101L, 202L);
            assertThat(persisted.getItems()).allSatisfy(item -> {
                assertThat(item.getId()).isNotNull();
                assertThat(item.getOrder()).isSameAs(persisted);
            });
        });
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void preservesSubmittedOrderingAndDuplicateProductsAfterReload() throws Exception {
        String body = """
                {"customerEmail":"Customer@Example.com","items":[
                  {"productId":7,"quantity":2,"unitPrice":1.25},
                  {"productId":3,"quantity":1,"unitPrice":0.50},
                  {"productId":7,"quantity":3,"unitPrice":2.00}
                ]}
                """;
        long id = id(create(body, null));

        MvcResult retrieved = mvc.perform(get(PATH + "/" + id))
                .andExpect(status().isOk()).andReturn();

        assertOrder(retrieved, id, "9.00", List.of(7L, 3L, 7L), List.of(2, 1, 3),
                List.of("1.25", "0.50", "2.00"));
    }

    @ParameterizedTest
    @MethodSource("idempotencyHeaders")
    void repeatedPostsAlwaysCreateIndependentlyRetrievableOrders(String key) throws Exception {
        long firstId = id(create(VALID_BODY, key));
        long secondId = id(create(VALID_BODY, key));

        assertThat(firstId).isNotEqualTo(secondId);
        assertThat(repository.count()).isEqualTo(2);
        for (long id : List.of(firstId, secondId)) {
            MvcResult retrieved = mvc.perform(get(PATH + "/" + id))
                    .andExpect(status().isOk()).andReturn();
            assertOrder(retrieved, id, "28.25", List.of(101L, 202L), List.of(2, 1),
                    List.of("12.50", "3.25"));
        }
        assertThat(repository.count()).isEqualTo(2);
    }

    static Stream<Arguments> idempotencyHeaders() {
        return Stream.of(Arguments.of((String) null), Arguments.of("same-key"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidBodies")
    void rejectsInvalidFieldsWithoutPersisting(String scenario, String body, String field) throws Exception {
        MvcResult result = mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andReturn();

        assertProblem(result, 400, "Bad Request", "Request validation failed", PATH);
        List<Map<String, String>> errors = errors(result);
        assertThat(errors).extracting(error -> error.get("field")).contains(field);
        assertValidationErrors(errors);
        assertThat(repository.count()).isZero();
    }

    static Stream<Arguments> invalidBodies() {
        Stream.Builder<Arguments> cases = Stream.builder();
        String item = "{\"productId\":1,\"quantity\":1,\"unitPrice\":1.00}";
        String[] emails = {null, "null", "\"\"", "\"   \"", "\"not-an-email\"",
                "\"" + "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63)
                        + "." + "d".repeat(63) + "\"" };
        for (int i = 0; i < emails.length; i++) {
            String emailProperty = emails[i] == null ? "" : "\"customerEmail\":" + emails[i] + ",";
            cases.add(Arguments.of("invalid email " + i,
                    "{" + emailProperty + "\"items\":[" + item + "]}", "customerEmail"));
        }
        for (String items : new String[] {"", ",\"items\":null", ",\"items\":[]"}) {
            cases.add(Arguments.of("invalid items " + items,
                    "{\"customerEmail\":\"customer@example.com\"" + items + "}", "items"));
        }
        cases.add(Arguments.of("null item",
                "{\"customerEmail\":\"customer@example.com\",\"items\":[null]}", "items[0]"));
        for (String field : List.of("productId", "quantity", "unitPrice")) {
            List<String> invalid = field.equals("unitPrice")
                    ? java.util.Arrays.asList(null, "null", "0", "-1", "1.001", "1000000000000")
                    : java.util.Arrays.asList(null, "null", "0", "-1");
            for (String value : invalid) {
                String product = field.equals("productId") ? value : "1";
                String quantity = field.equals("quantity") ? value : "1";
                String price = field.equals("unitPrice") ? value : "1.00";
                String line = "{"
                        + (product == null ? "" : "\"productId\":" + product + ",")
                        + (quantity == null ? "" : "\"quantity\":" + quantity + ",")
                        + (price == null ? "" : "\"unitPrice\":" + price + ",");
                line = line.substring(0, line.length() - 1) + "}";
                cases.add(Arguments.of("invalid " + field + " " + value,
                        "{\"customerEmail\":\"customer@example.com\",\"items\":[" + line + "]}",
                        "items[0]." + field));
            }
        }
        return cases.build();
    }

    @ParameterizedTest
    @MethodSource("unreadableBodies")
    void rejectsUnreadableOrMissingJson(String body) throws Exception {
        MvcResult result = mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andReturn();

        assertProblem(result, 400, "Bad Request", "Malformed or missing JSON request body", PATH);
        assertThat(repository.count()).isZero();
    }

    static Stream<String> unreadableBodies() {
        return Stream.of("", "{", "null",
                VALID_BODY.replace("\"quantity\":2", "\"quantity\":{}"),
                VALID_BODY.replace("\"quantity\":2", "\"quantity\":2147483648"),
                VALID_BODY.replace("\"productId\":101", "\"productId\":9223372036854775808"));
    }

    @Test
    void rejectsExcessiveAggregateTotalWithValidIndividualFields() throws Exception {
        String body = """
                {"customerEmail":"customer@example.com","items":[
                  {"productId":1,"quantity":2147483647,"unitPrice":999999999999.99}
                ]}
                """;

        MvcResult result = mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andReturn();

        assertProblem(result, 400, "Bad Request",
                "Calculated totalAmount exceeds the supported maximum", PATH);
        assertThat(repository.count()).isZero();
    }

    @Test
    void serviceProxyEnforcesCascadedValidationOutsideHttpRequests() {
        CreateOrderRequest request = new CreateOrderRequest("not-an-email",
                List.of(new OrderItemRequest(0L, 0, new BigDecimal("1.001"))));

        assertThatThrownBy(() -> service.createOrder(request))
                .isInstanceOf(ConstraintViolationException.class);

        assertThat(repository.count()).isZero();
    }

    @Test
    void serviceProxyRejectsANullCreateRequest() {
        assertThatThrownBy(() -> service.createOrder(null))
                .isInstanceOf(ConstraintViolationException.class);

        assertThat(repository.count()).isZero();
    }

    @ParameterizedTest
    @MethodSource("invalidServiceIds")
    void serviceProxyRejectsMissingOrNonpositiveIds(Long id) {
        assertThatThrownBy(() -> service.getOrder(id))
                .isInstanceOf(ConstraintViolationException.class);

        assertThat(repository.count()).isZero();
    }

    static Stream<Arguments> invalidServiceIds() {
        return Stream.of(Arguments.of((Long) null), Arguments.of(0L), Arguments.of(-1L));
    }

    @Test
    void returnsNotFoundForAnAbsentPositiveIdAndOmitsQueryFromInstance() throws Exception {
        String path = PATH + "/" + Long.MAX_VALUE;
        MvcResult result = mvc.perform(get(path).queryParam("trace", "not-in-instance"))
                .andExpect(status().isNotFound()).andReturn();

        assertProblem(result, 404, "Not Found", "Order " + Long.MAX_VALUE + " not found", path);
        assertThat(repository.count()).isZero();
    }

    @ParameterizedTest
    @MethodSource("invalidIds")
    void rejectsInvalidPathIds(String id, String detail, boolean validation) throws Exception {
        String path = PATH + "/" + id;
        MvcResult result = mvc.perform(get(path)).andExpect(status().isBadRequest()).andReturn();

        assertProblem(result, 400, "Bad Request", detail, path);
        if (validation) {
            assertThat(errors(result)).extracting(error -> error.get("field")).contains("id");
            assertValidationErrors(errors(result));
        }
        assertThat(repository.count()).isZero();
    }

    static Stream<Arguments> invalidIds() {
        return Stream.of(
                Arguments.of("0", "Request validation failed", true),
                Arguments.of("-1", "Request validation failed", true),
                Arguments.of("not-a-number", "Invalid request parameter", false),
                Arguments.of("9223372036854775808", "Invalid request parameter", false));
    }

    @Test
    void returnsSortedDeduplicatedErrorsForMultipleInvalidProperties() throws Exception {
        String body = """
                {"customerEmail":"","items":[
                  {"productId":0,"quantity":0,"unitPrice":0}, null
                ]}
                """;
        MvcResult result = mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andReturn();

        assertProblem(result, 400, "Bad Request", "Request validation failed", PATH);
        List<Map<String, String>> errors = errors(result);
        assertThat(errors).extracting(error -> error.get("field")).contains(
                "customerEmail", "items[0].productId", "items[0].quantity",
                "items[0].unitPrice", "items[1]");
        assertValidationErrors(errors);
        assertThat(repository.count()).isZero();
    }

    private MvcResult create(String body, String key) throws Exception {
        var request = post(PATH).contentType(MediaType.APPLICATION_JSON).content(body);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mvc.perform(request)
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.id").isNumber())
                .andReturn();
    }

    private static long id(MvcResult result) throws Exception {
        Number id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        assertThat(id.longValue()).isPositive();
        return id.longValue();
    }

    private static void assertOrder(MvcResult result, long id, String total,
                                    List<Long> products, List<Integer> quantities,
                                    List<String> prices) throws Exception {
        Map<String, Object> body = JsonPath.read(result.getResponse().getContentAsString(), "$");
        assertThat(body).containsOnlyKeys("id", "customerEmail", "items", "totalAmount");
        assertThat(((Number) body.get("id")).longValue()).isEqualTo(id);
        assertThat(body.get("customerEmail")).isEqualTo("Customer@Example.com");
        assertMoney(body.get("totalAmount"), total);
        List<Map<String, Object>> items = JsonPath.read(result.getResponse().getContentAsString(), "$.items");
        assertThat(items).hasSize(products.size());
        for (int index = 0; index < products.size(); index++) {
            Map<String, Object> item = items.get(index);
            assertThat(item).containsOnlyKeys("productId", "quantity", "unitPrice");
            assertThat(((Number) item.get("productId")).longValue()).isEqualTo(products.get(index));
            assertThat(((Number) item.get("quantity")).intValue()).isEqualTo(quantities.get(index));
            assertMoney(item.get("unitPrice"), prices.get(index));
        }
    }

    private static void assertMoney(Object value, String expected) {
        assertThat(value).isInstanceOf(Number.class);
        assertThat(new BigDecimal(value.toString())).isEqualByComparingTo(expected);
    }

    private static void assertProblem(MvcResult result, int status, String title,
                                      String detail, String instance) throws Exception {
        assertThat(MediaType.parseMediaType(result.getResponse().getContentType()))
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        Map<String, Object> body = JsonPath.read(result.getResponse().getContentAsString(), "$");
        assertThat(body).containsEntry("type", "about:blank")
                .containsEntry("title", title).containsEntry("status", status)
                .containsEntry("detail", detail).containsEntry("instance", instance);
    }

    private static List<Map<String, String>> errors(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.errors");
    }

    private static void assertValidationErrors(List<Map<String, String>> errors) {
        assertThat(errors).isNotEmpty().doesNotHaveDuplicates()
                .isSortedAccordingTo(Comparator.<Map<String, String>, String>comparing(error -> error.get("field"))
                        .thenComparing(error -> error.get("message")))
                .allSatisfy(error -> {
                    assertThat(error).containsOnlyKeys("field", "message");
                    assertThat(error.get("field")).isNotBlank();
                    assertThat(error.get("message")).isNotBlank();
                });
    }
}
