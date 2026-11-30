package com.example.orderservice.controller;

import com.example.orderservice.domain.Product;
import com.example.orderservice.repository.ProductRepository;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:inventory-test;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureMockMvc
class ProductControllerIntegrationTest {

    private static final String PRODUCTS = "/api/v1/products";
    private static final String SKU = "SKU-001";
    private static final String VALIDATION_DETAIL = "Request validation failed.";
    private static final String MALFORMED_DETAIL = "Malformed or missing request body.";
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ProductRepository repository;

    @BeforeEach
    void clearProducts() {
        repository.deleteAll();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "application/json", "*/*"})
    void createsAndRetrievesCommittedProductWithSupportedAcceptHeaders(String accept) throws Exception {
        MockHttpServletRequestBuilder request = post(PRODUCTS)
                .contentType(MediaType.APPLICATION_JSON)
                .content(productJson(SKU, " Widget ", "12.50", 10));
        if (!accept.isEmpty()) {
            request.accept(accept);
        }

        ResultActions creation = mvc.perform(request)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", PRODUCTS + "/" + SKU));
        assertProduct(creation, SKU, " Widget ", "12.50", 10);
        assertPersisted(SKU, " Widget ", "12.50", 10);
        assertThat(repository.count()).isEqualTo(1);

        assertProduct(mvc.perform(get(PRODUCTS + "/" + SKU)).andExpect(status().isOk()),
                SKU, " Widget ", "12.50", 10);
        assertPersisted(SKU, " Widget ", "12.50", 10);
    }

    @ParameterizedTest
    @MethodSource("validBoundaries")
    void acceptsValidStorageAndNumericBoundaries(
            String sku, String name, String price, int stock) throws Exception {
        ResultActions result = mvc.perform(post(PRODUCTS).contentType(MediaType.APPLICATION_JSON)
                        .content(productJson(sku, name, price, stock)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", PRODUCTS + "/" + sku));

        assertProduct(result, sku, name, price, stock);
        assertPersisted(sku, name, price, stock);
        assertThat(repository.count()).isEqualTo(1);
    }

    static Stream<Arguments> validBoundaries() {
        return Stream.of(
                Arguments.of("A", "N", "0.01", 0),
                Arguments.of("A".repeat(64), "N".repeat(255), "12.50", 10),
                Arguments.of("aBC._-1", " Name ", "99999999999999999.99", Integer.MAX_VALUE));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void duplicateCreationDoesNotOverwriteOrReplayTheOriginal(boolean changed) throws Exception {
        seed(SKU, 10);
        String body = changed
                ? productJson(SKU, "Replacement", "99.99", 999)
                : productJson(SKU, "Widget", "12.50", 10);

        assertProblem(mvc.perform(post(PRODUCTS).contentType(MediaType.APPLICATION_JSON).content(body)),
                409, "Conflict", "Product with SKU 'SKU-001' already exists.", PRODUCTS);

        assertPersisted(SKU, "Widget", "12.50", 10);
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void treatsSkuCaseAsSignificant() throws Exception {
        mvc.perform(post(PRODUCTS).contentType(MediaType.APPLICATION_JSON)
                        .content(productJson("ABC", "Upper", "1.00", 1)))
                .andExpect(status().isCreated());
        mvc.perform(post(PRODUCTS).contentType(MediaType.APPLICATION_JSON)
                        .content(productJson("abc", "Lower", "2.00", 2)))
                .andExpect(status().isCreated());

        assertProduct(mvc.perform(get(PRODUCTS + "/ABC")).andExpect(status().isOk()),
                "ABC", "Upper", "1.00", 1);
        assertProduct(mvc.perform(get(PRODUCTS + "/abc")).andExpect(status().isOk()),
                "abc", "Lower", "2.00", 2);
        assertPersisted("ABC", "Upper", "1.00", 1);
        assertPersisted("abc", "Lower", "2.00", 2);
        assertThat(repository.count()).isEqualTo(2);
    }

    @Test
    void unknownGetReturnsProblemWithPathWithoutQueryString() throws Exception {
        assertProblem(mvc.perform(get(PRODUCTS + "/MISSING").queryParam("debug", "true")),
                404, "Not Found", "Product with SKU 'MISSING' was not found.", PRODUCTS + "/MISSING");
        assertThat(repository.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 10})
    void reservationCommitsRemainingStockAndRetrievalAgrees(int quantity) throws Exception {
        seed(SKU, 10);

        assertProduct(mvc.perform(reserve(SKU, quantity)).andExpect(status().isOk()),
                SKU, "Widget", "12.50", 10 - quantity);
        assertPersisted(SKU, "Widget", "12.50", 10 - quantity);
        assertProduct(mvc.perform(get(PRODUCTS + "/" + SKU)).andExpect(status().isOk()),
                SKU, "Widget", "12.50", 10 - quantity);
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void repeatedReservationIsNotIdempotent() throws Exception {
        seed(SKU, 10);

        assertProduct(mvc.perform(reserve(SKU, 3)).andExpect(status().isOk()),
                SKU, "Widget", "12.50", 7);
        assertProduct(mvc.perform(reserve(SKU, 3)).andExpect(status().isOk()),
                SKU, "Widget", "12.50", 4);
        assertPersisted(SKU, "Widget", "12.50", 4);
        assertThat(repository.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void insufficientStockLeavesCommittedStateIntact(int stock) throws Exception {
        seed(SKU, stock);
        String path = PRODUCTS + "/" + SKU + "/reserve";

        assertProblem(mvc.perform(reserve(SKU, 3)), 409, "Conflict",
                "Insufficient stock for product with SKU 'SKU-001'.", path);

        assertPersisted(SKU, "Widget", "12.50", stock);
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void validReservationForUnknownSkuReturnsNotFound() throws Exception {
        assertProblem(mvc.perform(reserve("MISSING", 1)), 404, "Not Found",
                "Product with SKU 'MISSING' was not found.", PRODUCTS + "/MISSING/reserve");
        assertThat(repository.count()).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidCreations")
    void rejectsInvalidCreationWithoutPersisting(String scenario, String body, String field)
            throws Exception {
        MvcResult result = assertProblem(
                mvc.perform(post(PRODUCTS).contentType(MediaType.APPLICATION_JSON).content(body)),
                400, "Bad Request", VALIDATION_DETAIL, PRODUCTS);

        assertViolations(result, field);
        assertThat(repository.count()).isZero();
    }

    static Stream<Arguments> invalidCreations() {
        return Stream.of(
                invalidCreation("missing sku", "\"name\":\"Widget\",\"price\":1,\"availableStock\":0", "sku"),
                invalidCreation("null sku", "\"sku\":null,\"name\":\"Widget\",\"price\":1,\"availableStock\":0", "sku"),
                invalidCreation("empty sku", "\"sku\":\"\",\"name\":\"Widget\",\"price\":1,\"availableStock\":0", "sku"),
                invalidCreation("blank sku", "\"sku\":\" \",\"name\":\"Widget\",\"price\":1,\"availableStock\":0", "sku"),
                invalidCreation("leading sku whitespace", "\"sku\":\" SKU\",\"name\":\"Widget\",\"price\":1,\"availableStock\":0", "sku"),
                invalidCreation("trailing sku whitespace", "\"sku\":\"SKU \",\"name\":\"Widget\",\"price\":1,\"availableStock\":0", "sku"),
                invalidCreation("invalid sku punctuation", "\"sku\":\"bad!sku\",\"name\":\"Widget\",\"price\":1,\"availableStock\":0", "sku"),
                invalidCreation("sku starts with punctuation", "\"sku\":\"-SKU\",\"name\":\"Widget\",\"price\":1,\"availableStock\":0", "sku"),
                Arguments.of("sku too long", productJson("A".repeat(65), "Widget", "1", 0), "sku"),
                invalidCreation("missing name", "\"sku\":\"SKU\",\"price\":1,\"availableStock\":0", "name"),
                invalidCreation("null name", "\"sku\":\"SKU\",\"name\":null,\"price\":1,\"availableStock\":0", "name"),
                invalidCreation("empty name", "\"sku\":\"SKU\",\"name\":\"\",\"price\":1,\"availableStock\":0", "name"),
                invalidCreation("blank name", "\"sku\":\"SKU\",\"name\":\" \\t \",\"price\":1,\"availableStock\":0", "name"),
                Arguments.of("name too long", productJson("SKU", "N".repeat(256), "1", 0), "name"),
                invalidCreation("missing price", "\"sku\":\"SKU\",\"name\":\"Widget\",\"availableStock\":0", "price"),
                invalidCreation("null price", "\"sku\":\"SKU\",\"name\":\"Widget\",\"price\":null,\"availableStock\":0", "price"),
                Arguments.of("zero price", productJson("SKU", "Widget", "0", 0), "price"),
                Arguments.of("negative price", productJson("SKU", "Widget", "-0.01", 0), "price"),
                Arguments.of("excess price scale", productJson("SKU", "Widget", "1.001", 0), "price"),
                Arguments.of("excess integer digits", productJson("SKU", "Widget", "100000000000000000", 0), "price"),
                invalidCreation("missing stock", "\"sku\":\"SKU\",\"name\":\"Widget\",\"price\":1", "availableStock"),
                invalidCreation("null stock", "\"sku\":\"SKU\",\"name\":\"Widget\",\"price\":1,\"availableStock\":null", "availableStock"),
                Arguments.of("negative stock", productJson("SKU", "Widget", "1", -1), "availableStock"));
    }

    private static Arguments invalidCreation(String scenario, String fields, String field) {
        return Arguments.of(scenario, "{" + fields + "}", field);
    }

    @Test
    void validationIncludesEveryViolationSortedWithoutRejectedValues() throws Exception {
        MvcResult result = assertProblem(mvc.perform(post(PRODUCTS).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"!\",\"name\":\" \",\"price\":-1,\"availableStock\":-1}")),
                400, "Bad Request", VALIDATION_DETAIL, PRODUCTS);

        assertViolations(result, "availableStock", "name", "price", "sku");
        assertThat(repository.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"quantity\":null}", "{\"quantity\":0}", "{\"quantity\":-1}"})
    void rejectsInvalidReservationWithoutChangingStock(String body) throws Exception {
        seed(SKU, 10);
        String path = PRODUCTS + "/" + SKU + "/reserve";

        MvcResult result = assertProblem(mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                        .content(body)), 400, "Bad Request", VALIDATION_DETAIL, path);

        assertViolations(result, "quantity");
        assertPersisted(SKU, "Widget", "12.50", 10);
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void bodyValidationWinsOverUnknownProduct() throws Exception {
        String path = PRODUCTS + "/MISSING/reserve";

        MvcResult result = assertProblem(mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":0}")), 400, "Bad Request", VALIDATION_DETAIL, path);

        assertViolations(result, "quantity");
        assertThat(repository.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "{", "[]", "null",
            "{\"sku\":\"SKU\",\"name\":\"Widget\",\"price\":{},\"availableStock\":0}",
            "{\"sku\":\"SKU\",\"name\":\"Widget\",\"price\":[],\"availableStock\":0}",
            "{\"sku\":\"SKU\",\"name\":\"Widget\",\"price\":\"not-a-number\",\"availableStock\":0}",
            "{\"sku\":\"SKU\",\"name\":\"Widget\",\"price\":1,\"availableStock\":{}}",
            "{\"sku\":\"SKU\",\"name\":\"Widget\",\"price\":1,\"availableStock\":[]}",
            "{\"sku\":\"SKU\",\"name\":\"Widget\",\"price\":1,\"availableStock\":2147483648}"
    })
    void malformedCreationReturnsBadRequestWithoutPersistence(String body) throws Exception {
        assertProblem(mvc.perform(post(PRODUCTS).contentType(MediaType.APPLICATION_JSON).content(body)),
                400, "Bad Request", MALFORMED_DETAIL, PRODUCTS);
        assertThat(repository.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "{", "[]", "null", "{\"quantity\":{}}", "{\"quantity\":[]}",
            "{\"quantity\":\"not-a-number\"}", "{\"quantity\":2147483648}", "{\"quantity\":-2147483649}"
    })
    void malformedReservationReturnsBadRequestWithoutChangingStock(String body) throws Exception {
        seed(SKU, 10);
        String path = PRODUCTS + "/" + SKU + "/reserve";

        assertProblem(mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body)),
                400, "Bad Request", MALFORMED_DETAIL, path);

        assertPersisted(SKU, "Widget", "12.50", 10);
        assertThat(repository.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @MethodSource("invalidPathSkus")
    void invalidRoutablePathSkuIsValidatedOnGetAndReserve(String sku) throws Exception {
        seed(SKU, 10);
        String path = PRODUCTS + "/" + sku;

        assertViolations(assertProblem(mvc.perform(get(path)),
                400, "Bad Request", VALIDATION_DETAIL, path), "sku");
        assertViolations(assertProblem(mvc.perform(post(path + "/reserve")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}")),
                400, "Bad Request", VALIDATION_DETAIL, path + "/reserve"), "sku");

        assertPersisted(SKU, "Widget", "12.50", 10);
        assertThat(repository.count()).isEqualTo(1);
    }

    static Stream<String> invalidPathSkus() {
        return Stream.of("bad!sku", "A".repeat(65), "-SKU");
    }

    @Test
    void frameworkMediaTypeAndMethodErrorsAreNotConvertedToInternalErrors() throws Exception {
        seed(SKU, 10);

        mvc.perform(post(PRODUCTS).contentType(MediaType.TEXT_PLAIN)
                        .content(productJson("NEW", "Widget", "1", 1)))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(post(PRODUCTS + "/" + SKU + "/reserve")
                        .contentType(MediaType.TEXT_PLAIN).content("{\"quantity\":1}"))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(delete(PRODUCTS + "/" + SKU)).andExpect(status().isMethodNotAllowed());
        mvc.perform(get(PRODUCTS + "/" + SKU).accept(MediaType.APPLICATION_XML))
                .andExpect(status().isNotAcceptable());

        assertPersisted(SKU, "Widget", "12.50", 10);
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void concurrentOversellingHasOneWinnerAndOneConflict() throws Exception {
        seed(SKU, 10);

        List<MvcResult> results = concurrently(
                () -> mvc.perform(reserve(SKU, 7)).andReturn(),
                () -> mvc.perform(reserve(SKU, 7)).andReturn());

        assertThat(results).extracting(result -> result.getResponse().getStatus())
                .containsExactlyInAnyOrder(200, 409);
        for (MvcResult result : results) {
            if (result.getResponse().getStatus() == 409) {
                assertProblemPayload(result, 409, "Conflict",
                        "Insufficient stock for product with SKU 'SKU-001'.",
                        PRODUCTS + "/" + SKU + "/reserve");
            } else {
                assertProductPayload(result, SKU, "Widget", "12.50", 3);
            }
        }
        assertPersisted(SKU, "Widget", "12.50", 3);
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void concurrentSuccessfulReservationsDoNotLoseUpdates() throws Exception {
        seed(SKU, 10);

        List<MvcResult> results = concurrently(
                () -> mvc.perform(reserve(SKU, 3)).andReturn(),
                () -> mvc.perform(reserve(SKU, 3)).andReturn());

        assertThat(results).extracting(result -> result.getResponse().getStatus()).containsOnly(200);
        assertThat(results).extracting(result -> {
            Number stock = JsonPath.read(result.getResponse().getContentAsString(), "$.availableStock");
            return stock.intValue();
        }).containsExactlyInAnyOrder(7, 4);
        for (MvcResult result : results) {
            Number stock = JsonPath.read(result.getResponse().getContentAsString(), "$.availableStock");
            assertProductPayload(result, SKU, "Widget", "12.50", stock.intValue());
        }
        assertPersisted(SKU, "Widget", "12.50", 4);
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void concurrentCreationHasOneWinnerWithoutOverwrite() throws Exception {
        List<MvcResult> results = concurrently(
                () -> mvc.perform(post(PRODUCTS).contentType(MediaType.APPLICATION_JSON)
                        .content(productJson(SKU, "First", "1.00", 10))).andReturn(),
                () -> mvc.perform(post(PRODUCTS).contentType(MediaType.APPLICATION_JSON)
                        .content(productJson(SKU, "Second", "2.00", 20))).andReturn());

        assertThat(results).extracting(result -> result.getResponse().getStatus())
                .containsExactlyInAnyOrder(201, 409);
        Product saved = repository.findBySku(SKU).orElseThrow();
        for (MvcResult result : results) {
            if (result.getResponse().getStatus() == 409) {
                assertProblemPayload(result, 409, "Conflict",
                        "Product with SKU 'SKU-001' already exists.", PRODUCTS);
            } else {
                assertThat(result.getResponse().getHeader("Location")).isEqualTo(PRODUCTS + "/" + SKU);
                assertProductPayload(result, SKU, saved.getName(),
                        saved.getPrice().toPlainString(), saved.getAvailableStock());
            }
        }
        if (saved.getName().equals("First")) {
            assertPersisted(SKU, "First", "1.00", 10);
        } else {
            assertPersisted(SKU, "Second", "2.00", 20);
        }
        assertThat(repository.count()).isEqualTo(1);
    }

    private void seed(String sku, int stock) {
        repository.saveAndFlush(new Product(sku, "Widget", new BigDecimal("12.50"), stock));
    }

    private void assertPersisted(String sku, String name, String price, int stock) {
        Product product = repository.findBySku(sku).orElseThrow();
        assertThat(product.getId()).isNotNull();
        assertThat(product.getSku()).isEqualTo(sku);
        assertThat(product.getName()).isEqualTo(name);
        assertThat(product.getPrice()).isEqualByComparingTo(price);
        assertThat(product.getAvailableStock()).isEqualTo(stock);
    }

    private static String productJson(String sku, String name, String price, int stock) {
        return """
                {"sku":"%s","name":"%s","price":%s,"availableStock":%d}
                """.formatted(sku, name, price, stock);
    }

    private static MockHttpServletRequestBuilder reserve(String sku, int quantity) {
        return post(PRODUCTS + "/" + sku + "/reserve").contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":" + quantity + "}");
    }

    private static void assertProduct(
            ResultActions result, String sku, String name, String price, int stock) throws Exception {
        result.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.sku").value(sku))
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.price").isNumber())
                .andExpect(jsonPath("$.availableStock").value(stock))
                .andExpect(jsonPath("$.id").doesNotExist());
        assertProductPayload(result.andReturn(), sku, name, price, stock);
    }

    private static void assertProductPayload(
            MvcResult result, String sku, String name, String price, int stock) throws Exception {
        assertThat(MediaType.parseMediaType(result.getResponse().getContentType())
                .isCompatibleWith(MediaType.APPLICATION_JSON)).isTrue();
        Map<String, Object> payload = JSON.readValue(result.getResponse().getContentAsString(),
                new TypeReference<Map<String, Object>>() {});
        assertThat(payload).containsOnlyKeys("sku", "name", "price", "availableStock");
        assertThat(payload.get("sku")).isEqualTo(sku);
        assertThat(payload.get("name")).isEqualTo(name);
        assertThat(payload.get("price")).isInstanceOf(Number.class);
        assertThat(new BigDecimal(payload.get("price").toString())).isEqualByComparingTo(price);
        assertThat(((Number) payload.get("availableStock")).intValue()).isEqualTo(stock);
    }

    private static MvcResult assertProblem(
            ResultActions result, int code, String title, String detail, String path) throws Exception {
        MvcResult response = result.andExpect(status().is(code))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value(title))
                .andExpect(jsonPath("$.status").value(code))
                .andExpect(jsonPath("$.detail").value(detail))
                .andExpect(jsonPath("$.instance").value(path))
                .andReturn();
        assertProblemPayload(response, code, title, detail, path);
        return response;
    }

    private static void assertProblemPayload(
            MvcResult result, int code, String title, String detail, String path) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(code);
        assertThat(MediaType.parseMediaType(result.getResponse().getContentType())
                .isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        Map<String, Object> payload = JsonPath.read(result.getResponse().getContentAsString(), "$");
        assertThat(payload).containsEntry("type", "about:blank")
                .containsEntry("title", title).containsEntry("status", code)
                .containsEntry("detail", detail).containsEntry("instance", path);
        if (!VALIDATION_DETAIL.equals(detail)) {
            assertThat(payload).doesNotContainKey("violations");
        }
    }

    private static void assertViolations(MvcResult result, String... fields) throws Exception {
        List<Map<String, String>> violations =
                JsonPath.read(result.getResponse().getContentAsString(), "$.violations");
        assertThat(violations).isNotEmpty();
        assertThat(violations).extracting(violation -> violation.get("field")).contains(fields);
        assertThat(violations).isSortedAccordingTo(Comparator
                .comparing((Map<String, String> violation) -> violation.get("field"))
                .thenComparing(violation -> violation.get("message")));
        for (Map<String, String> violation : violations) {
            assertThat(violation).containsOnlyKeys("field", "message");
            assertThat(violation.get("message")).isNotBlank();
        }
    }

    private static List<MvcResult> concurrently(Callable<MvcResult> first, Callable<MvcResult> second)
            throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CyclicBarrier start = new CyclicBarrier(2);
        try {
            Future<MvcResult> firstResult = executor.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return first.call();
            });
            Future<MvcResult> secondResult = executor.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return second.call();
            });
            return List.of(firstResult.get(30, TimeUnit.SECONDS), secondResult.get(30, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }
}
