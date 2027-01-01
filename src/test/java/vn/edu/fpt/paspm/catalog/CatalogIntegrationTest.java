package vn.edu.fpt.paspm.catalog;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.test.web.servlet.MockMvc;

import vn.edu.fpt.paspm.auth.AuthService;
import vn.edu.fpt.paspm.user.User;
import vn.edu.fpt.paspm.user.UserRepository;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:catalog;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "paspm.otp-secret=test-only-otp-key-with-at-least-thirty-two-bytes",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.flyway.enabled=true", "paspm.jwt-secret=01234567890123456789012345678901",
        "paspm.bootstrap-email=", "paspm.bootstrap-password=",
        "paspm.store-time-zone=Asia/Ho_Chi_Minh"
})
@AutoConfigureMockMvc
class CatalogIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired AuthService auth;
    @Autowired ObjectMapper json;

    private String storeAdminToken;
    private String otherStoreToken;
    private int firstStoreId;
    private int secondStoreId;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM inventory_batch");
        jdbc.update("DELETE FROM product");
        jdbc.update("DELETE FROM category");
        firstStoreId = store("F02 Store A " + UUID.randomUUID());
        secondStoreId = store("F02 Store B " + UUID.randomUUID());
        storeAdminToken = token(active("catalog-a-" + UUID.randomUUID() + "@example.test", firstStoreId));
        otherStoreToken = token(active("catalog-b-" + UUID.randomUUID() + "@example.test", secondStoreId));
    }

    @Test
    void concurrentCreatesShareOneCategoryName() throws Exception {
        var start = new java.util.concurrent.CyclicBarrier(2);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<Integer> create = () -> {
                start.await(5, java.util.concurrent.TimeUnit.SECONDS);
                return mvc.perform(post("/api/categories").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Coffee\",\"status\":\"ACTIVE\"}"))
                        .andReturn().getResponse().getStatus();
            };
            var first = pool.submit(create);
            var second = pool.submit(create);
            assertEquals(List.of(201,409), java.util.stream.Stream.of(first.get(),second.get()).sorted().toList());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void duplicateCategoryNamesAreScopedAndLegacyRowsRemainUsable() throws Exception {
        jdbc.update("INSERT INTO category(store_id,name,status) VALUES (?, 'Tea','INACTIVE'), (?, 'tea','ACTIVE')",
                firstStoreId, firstStoreId);
        int id = jdbc.queryForObject("SELECT category_id FROM category WHERE store_id=? AND status='ACTIVE'",
                Integer.class, firstStoreId);
        String body = "{\"name\":\"  TEA  \",\"status\":\"ACTIVE\"}";
        mvc.perform(post("/api/categories").header("Authorization", "Bearer " + storeAdminToken)
                .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CATEGORY_NAME_DUPLICATE"));
        mvc.perform(post("/api/categories").header("Authorization", "Bearer " + otherStoreToken)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isCreated());
        mvc.perform(put("/api/categories/{id}", id).header("Authorization", "Bearer " + storeAdminToken)
                .contentType(MediaType.APPLICATION_JSON).content(body.replace("  TEA  ", "tea")))
                .andExpect(status().isOk());
        mvc.perform(put("/api/categories/{id}", id).header("Authorization", "Bearer " + storeAdminToken)
                .contentType(MediaType.APPLICATION_JSON).content(body.replace("  TEA  ", "TEA")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CATEGORY_NAME_DUPLICATE"));
    }

    @Test
    void catalogRequiresAuthenticationAndAuthorizedStoreRole() throws Exception {
        mvc.perform(get("/api/categories")).andExpect(status().isUnauthorized());

        User merchandiser = active("catalog-merch-" + UUID.randomUUID() + "@example.test", "MERCHANDISER", firstStoreId);
        mvc.perform(get("/api/categories").header("Authorization", "Bearer " + token(merchandiser)))
                .andExpect(status().isOk());
        User system = active("catalog-system-" + UUID.randomUUID() + "@example.test", "SYSTEM_ADMIN", null);
        mvc.perform(get("/api/categories").header("Authorization", "Bearer " + token(system)))
                .andExpect(status().isForbidden());
    }

    @Test
    void categoryAndProductAreScopedToAuthenticatedStore() throws Exception {
        String category = """
                {"name":"Dairy","status":"ACTIVE"}
                """;
        String response = mvc.perform(post("/api/categories")
                        .header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(category))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Dairy"))
                .andReturn().getResponse().getContentAsString();
        int categoryId = json.readTree(response).get("id").asInt();

        mvc.perform(get("/api/categories/{id}", categoryId)
                        .header("Authorization", "Bearer " + otherStoreToken))
                .andExpect(status().isNotFound());
        mvc.perform(put("/api/categories/{id}", categoryId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Milk & Dairy\",\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Milk & Dairy"));
        mvc.perform(patch("/api/categories/{id}/status", categoryId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"INACTIVE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"));

        String product = """
                {"name":"Fresh Milk","categoryId":%d,"unit":"bottle","requiresExpiry":true,"sellingPrice":2.50,"costPrice":1.25,"status":"ACTIVE","imageUrl":"https://images.example/milk.jpg","description":"Fresh milk"}
                """.formatted(categoryId);
        String forgedStoreProduct = product.replace("{\"name\":", "{\"storeId\":" + secondStoreId + ",\"name\":");
        mvc.perform(post("/api/products")
                        .header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(forgedStoreProduct))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/products")
                        .header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(product.replace("Fresh Milk", " ")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("name"));
        // F09 display metadata: only absolute HTTP(S) image URLs are stored.
        mvc.perform(post("/api/products")
                        .header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(product.replace("https://images.example/milk.jpg", "javascript:alert(1)")))
                .andExpect(status().isBadRequest());
        String productResponse = mvc.perform(post("/api/products")
                        .header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(product))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.stockQuantity").value(0))
                .andExpect(jsonPath("$.imageUrl").value("https://images.example/milk.jpg"))
                .andExpect(jsonPath("$.description").value("Fresh milk"))
                .andReturn().getResponse().getContentAsString();
        int productId = json.readTree(productResponse).get("id").asInt();
        org.junit.jupiter.api.Assertions.assertEquals(String.format(java.util.Locale.ROOT, "SKU-%011d", productId),
                json.readTree(productResponse).get("sku").asText());

        mvc.perform(get("/api/products?search=MILK&categoryId={categoryId}&status=ACTIVE&page=0&pageSize=5", categoryId)
                        .header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(productId));
        mvc.perform(put("/api/products/{id}", productId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(product.replace("Fresh Milk", "Fresh Milk Updated")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Fresh Milk Updated"))
                .andExpect(jsonPath("$.imageUrl").value("https://images.example/milk.jpg"))
                .andExpect(jsonPath("$.description").value("Fresh milk"));
        mvc.perform(patch("/api/products/{id}/status", productId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"INACTIVE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"));
        mvc.perform(patch("/api/products/{id}/status", productId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));

        mvc.perform(post("/api/products")
                        .header("Authorization", "Bearer " + otherStoreToken)
                        .contentType(MediaType.APPLICATION_JSON).content(product))
                .andExpect(status().isNotFound());

        String batchResponse = mvc.perform(post("/api/products/{id}/batches", productId)
                        .header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"receivedAt\":\"2026-10-01T10:00:00Z\",\"expiryDate\":\"2099-12-31\",\"initialQuantity\":12}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.remainingQuantity").value(12))
                .andExpect(jsonPath("$.batchCode").value("BATCH-20261001-001"))
                .andReturn().getResponse().getContentAsString();
        int batchId = json.readTree(batchResponse).get("id").asInt();
        mvc.perform(get("/api/products/{id}/batches", productId).header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].batchCode").value("BATCH-20261001-001"));
        mvc.perform(get("/api/inventory-batches/{id}", batchId).header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.initialQuantity").value(12));
        mvc.perform(patch("/api/inventory-batches/{id}", batchId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"remainingQuantity\":5,\"status\":\"BLOCKED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.remainingQuantity").value(5))
                .andExpect(jsonPath("$.status").value("BLOCKED"));

        mvc.perform(post("/api/products/{id}/batches", productId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"receivedAt\":\"2026-10-01T10:00:00Z\",\"initialQuantity\":2}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/products/{id}/batches", productId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":99,\"receivedAt\":\"2026-10-01T10:00:00Z\","
                                + "\"expiryDate\":\"2099-12-31\",\"initialQuantity\":2}"))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/products/{id}", productId).header("Authorization", "Bearer " + otherStoreToken))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/inventory-batches/{id}", batchId).header("Authorization", "Bearer " + otherStoreToken))
                .andExpect(status().isNotFound());
        mvc.perform(patch("/api/inventory-batches/{id}", batchId).header("Authorization", "Bearer " + otherStoreToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"remainingQuantity\":1}"))
                .andExpect(status().isNotFound());
        mvc.perform(patch("/api/inventory-batches/{id}", batchId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"remainingQuantity\":13}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/products/{id}/batches", productId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"receivedAt\":\"2026-10-02T10:00:00Z\",\"expiryDate\":\"2099-12-31\",\"initialQuantity\":12}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.batchCode").value("BATCH-20261002-002"));

        mvc.perform(post("/api/products/{id}/batches", productId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"batchCode\":\"CLIENT-BATCH\",\"receivedAt\":\"2026-10-01T10:00:00Z\","
                                + "\"expiryDate\":\"2099-12-31\",\"initialQuantity\":1}"))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/products/2147483000").header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsClientSuppliedSkuNegativePriceAndInvalidBatchQuantities() throws Exception {
        int categoryId = createCategory("Produce");
        String product = """
                {"name":"Apple","categoryId":%d,"unit":"each","requiresExpiry":false,"sellingPrice":1,"costPrice":0.5,"status":"ACTIVE"}
                """.formatted(categoryId);
        String response = mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(product))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        int productId = json.readTree(response).get("id").asInt();
        org.junit.jupiter.api.Assertions.assertEquals(String.format(java.util.Locale.ROOT, "SKU-%011d", productId),
                json.readTree(response).get("sku").asText());

        mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(product))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRODUCT_NAME_ALREADY_EXISTS"));
        mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(product.replace("{\"name\":", "{\"sku\":\"SKU-99999999999\",\"name\":")))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(product.replace("\"sellingPrice\":1", "\"sellingPrice\":-1")))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/products/{id}/batches", productId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"receivedAt\":\"2026-10-01T10:00:00Z\",\"initialQuantity\":-1}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void concurrentBatchCreatesUseUniquePerProductSequence() throws Exception {
        int productId = createProduct("SKU-CONCUR-0001", "Concurrent batches", false);
        int count = 4;
        ExecutorService executor = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> responses = new ArrayList<>();
        try {
            for (int i = 0; i < count; i++) {
                responses.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return mvc.perform(post("/api/products/{id}/batches", productId)
                                    .header("Authorization", "Bearer " + storeAdminToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"receivedAt\":\"2026-10-01T20:00:00Z\",\"initialQuantity\":1}"))
                            .andReturn().getResponse().getContentAsString();
                }));
            }
            ready.await();
            start.countDown();
            TreeSet<String> codes = new TreeSet<>();
            for (Future<String> response : responses) {
                var result = json.readTree(response.get());
                assertTrue(result.path("id").asInt() > 0);
                codes.add(result.path("batchCode").asText());
            }
            assertEquals(java.util.Set.of("BATCH-20261002-001", "BATCH-20261002-002",
                    "BATCH-20261002-003", "BATCH-20261002-004"), codes);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void productIdsAndSkusAreServerGeneratedAndSimilarNamesRequireConfirmation() throws Exception {
        int categoryId = createCategory("Catalog");
        String firstProduct = productBody(" sku-abcd-000001 ", "Fresh Milk", categoryId, "bottle", false, 2, 1, "ACTIVE", null);
        String created = mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(firstProduct))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andReturn().getResponse().getContentAsString();
        int productId = json.readTree(created).get("id").asInt();
        org.junit.jupiter.api.Assertions.assertTrue(productId > 0);
        org.junit.jupiter.api.Assertions.assertEquals(String.format(java.util.Locale.ROOT, "SKU-%011d", productId),
                json.readTree(created).get("sku").asText());

        String attemptedSkuOverride = firstProduct.replace("{\"name\":", "{\"sku\":\"SKU-00000000001\",\"name\":");
        mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(attemptedSkuOverride))
                .andExpect(status().isBadRequest());

        String similar = productBody("SKU-ABCD-000002", "Fresh Milks", categoryId, "bottle", false, 2, 1, "ACTIVE", null);
        mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(similar))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRODUCT_NAME_CONFIRMATION_REQUIRED"))
                .andExpect(jsonPath("$.confirmWith").value("confirmSimilarName=true"));
        org.junit.jupiter.api.Assertions.assertEquals(1,
                jdbc.queryForObject("SELECT COUNT(*) FROM product WHERE store_id=?", Integer.class, firstStoreId));

        String confirmed = similar.replace("\"status\":\"ACTIVE\"", "\"status\":\"ACTIVE\",\"confirmSimilarName\":true");
        mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(confirmed))
                .andExpect(status().isCreated());
        String conflictingUpdate = firstProduct.replace("\"name\":\"Fresh Milk\"", "\"name\":\"Fresh Milka\"");
        mvc.perform(put("/api/products/{id}", productId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(conflictingUpdate))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRODUCT_NAME_CONFIRMATION_REQUIRED"));
        mvc.perform(get("/api/products/{id}", productId).header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Fresh Milk"));
        mvc.perform(put("/api/products/{id}", productId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(conflictingUpdate.replace("\"status\":\"ACTIVE\"", "\"status\":\"ACTIVE\",\"confirmSimilarName\":true")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Fresh Milka"));

        String otherStoreProduct = productBody(" sku-abcd-000001 ", "Other Store Product", null,
                "each", false, 1, 1, "ACTIVE", null);
        String otherStoreCreated = mvc.perform(post("/api/products").header("Authorization", "Bearer " + otherStoreToken)
                        .contentType(MediaType.APPLICATION_JSON).content(otherStoreProduct))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertNotEquals(json.readTree(created).get("sku").asText(),
                json.readTree(otherStoreCreated).get("sku").asText());

        mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(firstProduct.replace("{\"name\":", "{\"id\":999,\"name\":")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void productSortingSupportsAllowlistedColumnsAndStablePagination() throws Exception {
        int alphaCategory = createCategory("A Category");
        int zuluCategory = createCategory("Z Category");
        String alphaResponse = mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(productBody("SKU-SORTA-00001", "Apple", alphaCategory, "box", false, 1, 1, "ACTIVE", null)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        int alphaId = json.readTree(alphaResponse).get("id").asInt();
        String zuluResponse = mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(productBody("SKU-SORTZ-00001", "Zucchini", zuluCategory, "each", true, 2, 2, "INACTIVE", null)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        int zuluId = json.readTree(zuluResponse).get("id").asInt();

        createBatch(alphaId, null, 1);
        createBatch(zuluId, java.time.LocalDate.now().plusDays(30), 2);
        mvc.perform(get("/api/products/{id}/batches", alphaId).header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].batchCode").value("BATCH-20261001-001"));
        mvc.perform(get("/api/products/{id}/batches", zuluId).header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].batchCode").value("BATCH-20261001-001"));

        for (String sortBy : java.util.List.of("name", "sku", "category", "unit", "costPrice",
                "sellingPrice", "status", "requiresExpiry", "stockQuantity")) {
            mvc.perform(get("/api/products?sortBy={sortBy}&sortDirection=asc", sortBy)
                            .header("Authorization", "Bearer " + storeAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].id").value(alphaId))
                    .andExpect(jsonPath("$.content[1].id").value(zuluId));
            mvc.perform(get("/api/products?sortBy={sortBy}&sortDirection=desc", sortBy)
                            .header("Authorization", "Bearer " + storeAdminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].id").value(zuluId))
                    .andExpect(jsonPath("$.content[1].id").value(alphaId));
        }

        String tiedName = productBody("SKU-SORTA-00002", "Apple Tie", alphaCategory, "box", false, 1, 1,
                "ACTIVE", true);
        String tiedResponse = mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(tiedName))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        int tiedId = json.readTree(tiedResponse).get("id").asInt();
        mvc.perform(get("/api/products?sortBy=name&sortDirection=asc&page=0&pageSize=1")
                        .header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].id").value(alphaId));
        mvc.perform(get("/api/products?sortBy=name&sortDirection=asc&page=1&pageSize=1")
                        .header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].id").value(tiedId));
        mvc.perform(get("/api/products?sortBy=sku%20DESC").header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isBadRequest());
    }

    @Test
    void batchExpiryCanBeCorrectedAndClearedOnlyWhenAllowed() throws Exception {
        int expiringProduct = createProduct("SKU-EXPIRY-0001", "Required expiry", true);
        mvc.perform(get("/api/products/{id}", expiringProduct).header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.requiresExpiry").value(true));
        java.time.LocalDate expiry = java.time.LocalDate.now().plusDays(30);
        String batchResponse = mvc.perform(post("/api/products/{id}/batches", expiringProduct)
                        .header("Authorization", "Bearer " + storeAdminToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"receivedAt\":\"2026-10-01T10:00:00Z\","
                                + "\"expiryDate\":\"" + expiry + "\",\"initialQuantity\":10,\"pushDay\":\""
                                + expiry.minusDays(2) + "\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.id").isNumber())
                .andReturn().getResponse().getContentAsString();
        int batchId = json.readTree(batchResponse).get("id").asInt();

        mvc.perform(patch("/api/inventory-batches/{id}", batchId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expiryDate\":\"" + expiry.minusDays(3) + "\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/api/inventory-batches/{id}", batchId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expiryDate\":null}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/api/inventory-batches/{id}", batchId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expiryDate\":\"" + expiry.plusDays(5) + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.expiryDate").value(expiry.plusDays(5).toString()));
        mvc.perform(delete("/api/inventory-batches/{id}/expiry-date", batchId)
                        .header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isBadRequest());

        mvc.perform(patch("/api/inventory-batches/{id}", batchId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"remainingQuantity\":-1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/api/inventory-batches/{id}", batchId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"remainingQuantity\":11}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/api/inventory-batches/{id}", batchId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"batchCode\":\"CHANGED\",\"receivedAt\":\"2026-10-02T10:00:00Z\","
                                + "\"initialQuantity\":50}"))
                .andExpect(status().isBadRequest());

        int optionalProduct = createProduct("SKU-OPTIONAL-01", "Optional expiry", false);
        mvc.perform(get("/api/products/{id}", optionalProduct).header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.requiresExpiry").value(false));
        int optionalBatch = createBatch(optionalProduct, expiry, 5);
        mvc.perform(patch("/api/inventory-batches/{id}", optionalBatch)
                        .header("Authorization", "Bearer " + storeAdminToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expiryDate\":\"" + expiry.plusDays(2) + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.expiryDate").value(expiry.plusDays(2).toString()));
        mvc.perform(delete("/api/inventory-batches/{id}/expiry-date", optionalBatch)
                        .header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.expiryDate").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(delete("/api/inventory-batches/{id}/expiry-date", optionalBatch)
                        .header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.expiryDate").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(patch("/api/inventory-batches/{id}", batchId)
                        .header("Authorization", "Bearer " + otherStoreToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"remainingQuantity\":1}"))
                .andExpect(status().isNotFound());

        User merchandiser = active("catalog-batch-merch-" + UUID.randomUUID() + "@example.test",
                "MERCHANDISER", firstStoreId);
        mvc.perform(patch("/api/inventory-batches/{id}", optionalBatch)
                        .header("Authorization", "Bearer " + token(merchandiser)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"remainingQuantity\":1}"))
                .andExpect(status().isForbidden());

        int legacyProduct = createProduct("SKU-LEGACY-0001", "Legacy batch", false);
        createBatch(legacyProduct, null, 3);
        String enableExpiry = productBody("SKU-LEGACY-0001", "Legacy batch", null, "each", true,
                1, 1, "ACTIVE", null);
        mvc.perform(put("/api/products/{id}", legacyProduct).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(enableExpiry))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/products/{id}", legacyProduct).header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.requiresExpiry").value(false));
    }

    @Test
    void productWriteHidesCategoryOwnedByAnotherStore() throws Exception {
        jdbc.update("INSERT INTO category(store_id, name, status) VALUES (?, 'Foreign category', 'ACTIVE')", secondStoreId);
        int foreignCategoryId = jdbc.queryForObject(
                "SELECT category_id FROM category WHERE store_id=? AND name='Foreign category'",
                Integer.class, secondStoreId);
        String product = """
                {"name":"Foreign category product","categoryId":%d,"unit":"each","requiresExpiry":false,"sellingPrice":1,"costPrice":0.5,"status":"ACTIVE"}
                """.formatted(foreignCategoryId);

        mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(product))
                .andExpect(status().isNotFound());
    }

    @Test
    void activeCategoryLimitCountsOnlyActiveCategoriesAndIsStoreScoped() throws Exception {
        List<Integer> activeIds = new ArrayList<>();
        for (int i = 0; i < 29; i++) activeIds.add(createCategory("Category cap " + i));

        String inactiveResponse = mvc.perform(post("/api/categories")
                        .header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Inactive category\",\"status\":\"INACTIVE\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        int inactiveId = json.readTree(inactiveResponse).get("id").asInt();

        createCategory("Category cap 29");
        mvc.perform(post("/api/categories")
                        .header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Category cap 30\",\"status\":\"ACTIVE\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CATEGORY_ACTIVE_LIMIT_EXCEEDED"));

        mvc.perform(patch("/api/categories/{id}/status", activeIds.get(0))
                        .header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"INACTIVE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"));
        mvc.perform(patch("/api/categories/{id}/status", inactiveId)
                        .header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        assertEquals(30, jdbc.queryForObject(
                "SELECT COUNT(*) FROM category WHERE store_id=? AND status='ACTIVE'", Integer.class, firstStoreId));

        mvc.perform(post("/api/categories")
                        .header("Authorization", "Bearer " + otherStoreToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Store B category\",\"status\":\"ACTIVE\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void productLimitCountsInactiveButNotSoftDeletedProductsAndIsStoreScoped() throws Exception {
        int actor = jdbc.queryForObject("""
                SELECT u.user_id FROM app_user u JOIN role r ON r.role_id=u.role_id
                WHERE u.store_id=? AND r.code='STORE_ADMIN'
                ORDER BY u.user_id DESC LIMIT 1
                """, Integer.class, firstStoreId);
        List<Object[]> existing = new ArrayList<>();
        for (int i = 0; i < 499; i++) {
            String name = "Quota product " + i;
            existing.add(new Object[] {firstStoreId, "QUOTA-" + i, name,
                    name.toLowerCase(java.util.Locale.ROOT).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    i == 498 ? "INACTIVE" : "ACTIVE"});
        }
        jdbc.batchUpdate("""
                INSERT INTO product(store_id,sku,name,name_key,unit,requires_expiry,selling_price,cost_price,status)
                VALUES (?,?,?,?,'each',FALSE,1,1,?)
                """, existing);
        jdbc.update("""
                INSERT INTO product(store_id,sku,name,name_key,unit,requires_expiry,selling_price,cost_price,status,deleted_at,deleted_by)
                VALUES (?, 'QUOTA-DELETED', 'Soft deleted quota product', NULL, 'each', FALSE, 1, 1, 'INACTIVE', CURRENT_TIMESTAMP, ?)
                """, firstStoreId, actor);

        int fiveHundredth = createProduct("ignored", "Fresh milk new", false);
        assertEquals(500, jdbc.queryForObject(
                "SELECT COUNT(*) FROM product WHERE store_id=? AND deleted_at IS NULL", Integer.class, firstStoreId));
        mvc.perform(patch("/api/products/{id}/status", fiveHundredth)
                        .header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"INACTIVE\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/products")
                        .header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(productBody("ignored", "Banana cap", null, "each", false, 1, 1, "ACTIVE", null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRODUCT_STORE_LIMIT_EXCEEDED"));

        mvc.perform(delete("/api/products/{id}", fiveHundredth).header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isNoContent());
        createProduct("ignored", "Fresh milk replacement", false);
        assertEquals(500, jdbc.queryForObject(
                "SELECT COUNT(*) FROM product WHERE store_id=? AND deleted_at IS NULL", Integer.class, firstStoreId));

        mvc.perform(post("/api/products")
                        .header("Authorization", "Bearer " + otherStoreToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(productBody("ignored", "Store B product", null, "each", false, 1, 1, "ACTIVE", null)))
                .andExpect(status().isCreated());
    }

    @Test
    void openApiListsF02Endpoints() throws Exception {
        var result = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/categories']").exists())
                .andExpect(jsonPath("$.paths['/api/categories/{id}']").exists())
                .andExpect(jsonPath("$.paths['/api/products']").exists())
                .andExpect(jsonPath("$.paths['/api/products'].post.description").value(
                        org.hamcrest.Matchers.containsString("PRODUCT_NAME_CONFIRMATION_REQUIRED")))
                .andExpect(jsonPath("$.paths['/api/products/{id}']").exists())
                .andExpect(jsonPath("$.paths['/api/products/{id}/status']").exists())
                .andExpect(jsonPath("$.paths['/api/products/{id}/batches']").exists())
                .andExpect(jsonPath("$.paths['/api/products/{id}/inventory-summary']").exists())
                .andExpect(jsonPath("$.paths['/api/inventory-batches/{id}']").exists())
                .andExpect(jsonPath("$.paths['/api/inventory-batches/{id}/push-day'].delete").exists())
                .andExpect(jsonPath("$.paths['/api/inventory-batches/{id}/expiry-date'].delete").exists())
                .andExpect(jsonPath("$.paths['/api/products/{id}'].delete.responses['204']").exists())
                .andExpect(jsonPath("$.paths['/api/products/{id}'].delete.responses['409']").exists())
                .andExpect(jsonPath("$.components.schemas.BatchView.properties.effectiveStatus").exists())
                .andExpect(jsonPath("$.components.schemas.BatchView.properties.daysToExpiry").exists())
                .andExpect(jsonPath("$.components.schemas.BatchView.properties.warnings").exists())
                .andExpect(jsonPath("$.components.schemas.InventorySummary.properties.batchesMissingPushDay").exists())
                .andExpect(jsonPath("$.components.schemas.ProductRequest.properties.confirmSimilarName").exists())
                .andExpect(jsonPath("$.components.schemas.ProductRequest.properties.sku").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.BatchCreateRequest.properties.batchCode").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.ProductView.properties.id.readOnly").value(true))
                .andExpect(jsonPath("$.components.schemas.ProductView.properties.sku.readOnly").value(true))
                .andExpect(jsonPath("$.components.schemas.BatchView.properties.batchCode.readOnly").value(true))
                .andExpect(jsonPath("$.components.schemas.BatchPatchRequest.properties.expiryDate").exists())
                .andReturn();
        String exportDir = System.getProperty("paspm.f02.export-dir");
        if (exportDir != null) {
            java.nio.file.Path directory = java.nio.file.Path.of(exportDir);
            java.nio.file.Files.createDirectories(directory);
            java.nio.file.Files.writeString(directory.resolve("openapi.json"),
                    json.readTree(result.getResponse().getContentAsString()).toPrettyString());
        }
    }

    @Test
    void databaseConstraintsRejectCrossStoreCategoriesAndInvalidInventory() throws Exception {
        int categoryId = createCategory("Owned by Store A");
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO product(store_id, category_id, sku, name, unit, requires_expiry,
                                    selling_price, cost_price, status)
                VALUES (?, ?, 'FOREIGN-CATEGORY', 'Foreign category', 'each', FALSE, 1, 1, 'ACTIVE')
                """, secondStoreId, categoryId));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO product(store_id, sku, name, unit, requires_expiry, selling_price, cost_price, status)
                VALUES (?, 'NEG-PRICE', 'Negative price', 'each', FALSE, -1, 1, 'ACTIVE')
                """, firstStoreId));
    }

    @Test
    void inventorySummarySeparatesExpiredBlockedAndSellableBatches() throws Exception {
        int categoryId = createCategory("Summary category");
        String productBody = """
                {"name":"Summary Product","categoryId":%d,"unit":"each","requiresExpiry":true,"sellingPrice":1,"costPrice":0.5,"status":"ACTIVE"}
                """.formatted(categoryId);
        String response = mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(productBody))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        int productId = json.readTree(response).get("id").asInt();
        mvc.perform(get("/api/products/{id}/inventory-summary", productId)
                        .header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalQuantity").value(0))
                .andExpect(jsonPath("$.sellableQuantity").value(0))
                .andExpect(jsonPath("$.expiredQuantity").value(0))
                .andExpect(jsonPath("$.blockedQuantity").value(0));

        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        createBatch(productId, today.minusDays(1), 3);   // expired yesterday
        createBatch(productId, today, 4);                // expires today: still sellable (R1)
        createBatch(productId, today.plusDays(5), 5);
        int blockedExpiredBatchId = createBatch(productId, today.minusDays(3), 6);
        mvc.perform(patch("/api/inventory-batches/{id}", blockedExpiredBatchId)
                        .header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"BLOCKED\"}"))
                .andExpect(status().isOk());
        int blockedBatchId = createBatch(productId, today.plusDays(10), 2);
        mvc.perform(patch("/api/inventory-batches/{id}", blockedBatchId)
                        .header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"BLOCKED\"}"))
                .andExpect(status().isOk());
        createBatch(productId, today.plusDays(30), 7);

        // DEC-20261124-01: expired = today > expiryDate; EXPIRED wins over BLOCKED; buckets never overlap.
        mvc.perform(get("/api/products/{id}/inventory-summary?expiringWithinDays=7", productId)
                        .header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalQuantity").value(27))
                .andExpect(jsonPath("$.sellableQuantity").value(16))
                .andExpect(jsonPath("$.expiredQuantity").value(9))
                .andExpect(jsonPath("$.blockedQuantity").value(2))
                .andExpect(jsonPath("$.expiringSoonQuantity").value(9))
                // DEC-20261124-02: no batch has a push day; the four that are not expired warn
                .andExpect(jsonPath("$.batchesMissingPushDay").value(4));

        mvc.perform(get("/api/products/{id}/inventory-summary?expiringWithinDays=-1", productId)
                        .header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/products/{id}/inventory-summary", productId)
                        .header("Authorization", "Bearer " + otherStoreToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void batchViewExposesEffectiveStatusDaysToExpiryAndMissingPushDayWarning() throws Exception {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        int tracked = createProduct("SKU-IGNORED-A", "Tracked product", true);
        int untracked = createProduct("SKU-IGNORED-B", "Untracked product", false);

        int expiresToday = createBatch(tracked, today, 4);
        mvc.perform(get("/api/inventory-batches/{id}", expiresToday).header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.effectiveStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.daysToExpiry").value(0))
                .andExpect(jsonPath("$.pushDay").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.warnings[0]").value("MISSING_PUSH_DAY"))
                .andExpect(jsonPath("$.warnings.length()").value(1));

        int expiredYesterday = createBatch(tracked, today.minusDays(1), 3);
        mvc.perform(get("/api/inventory-batches/{id}", expiredYesterday).header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.effectiveStatus").value("EXPIRED"))
                .andExpect(jsonPath("$.daysToExpiry").value(-1))
                .andExpect(jsonPath("$.warnings.length()").value(0));

        // BLOCKED + expired is EXPIRED; BLOCKED and not expired stays BLOCKED (and still warns about the push day)
        mvc.perform(patch("/api/inventory-batches/{id}", expiredYesterday).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"BLOCKED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("BLOCKED"))
                .andExpect(jsonPath("$.effectiveStatus").value("EXPIRED"));
        mvc.perform(patch("/api/inventory-batches/{id}", expiresToday).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"BLOCKED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.effectiveStatus").value("BLOCKED"))
                .andExpect(jsonPath("$.warnings[0]").value("MISSING_PUSH_DAY"));

        // An expired batch can still be edited; moving its expiry date forward un-expires it (nothing is stored)
        mvc.perform(patch("/api/inventory-batches/{id}", expiredYesterday).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"remainingQuantity\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.remainingQuantity").value(1))
                .andExpect(jsonPath("$.effectiveStatus").value("EXPIRED"));
        mvc.perform(patch("/api/inventory-batches/{id}", expiredYesterday).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expiryDate\":\"" + today.plusDays(3) + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.effectiveStatus").value("BLOCKED"))
                .andExpect(jsonPath("$.daysToExpiry").value(3));
        // EXPIRED is derived only: it can never be written
        mvc.perform(patch("/api/inventory-batches/{id}", expiredYesterday).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"EXPIRED\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/api/inventory-batches/{id}", expiredYesterday).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"INACTIVE\"}"))
                .andExpect(status().isBadRequest());

        // a push day silences the warning; products without expiry tracking never warn; no expiry date => daysToExpiry null
        var withPushDay = new java.util.LinkedHashMap<String, Object>();
        withPushDay.put("receivedAt", "2026-10-01T10:00:00Z");
        withPushDay.put("expiryDate", today.plusDays(10).toString());
        withPushDay.put("pushDay", today.plusDays(5).toString());
        withPushDay.put("initialQuantity", 2);
        mvc.perform(post("/api/products/{id}/batches", tracked).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(withPushDay)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.pushDay").value(today.plusDays(5).toString()))
                .andExpect(jsonPath("$.warnings.length()").value(0));
        int untrackedBatch = createBatch(untracked, null, 5);
        mvc.perform(get("/api/products/{id}/batches", untracked).header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(untrackedBatch))
                .andExpect(jsonPath("$[0].daysToExpiry").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$[0].effectiveStatus").value("ACTIVE"))
                .andExpect(jsonPath("$[0].warnings.length()").value(0));
    }

    @Test
    void creatingABatchWithoutPushDayNeverAutoFillsIt() throws Exception {
        int tracked = createProduct("SKU-IGNORED-C", "No default push day", true);
        java.time.LocalDate expiry = java.time.LocalDate.now().plusDays(30);
        int batchId = createBatch(tracked, expiry, 6);
        mvc.perform(get("/api/inventory-batches/{id}", batchId).header("Authorization", "Bearer " + storeAdminToken))
                .andExpect(jsonPath("$.pushDay").value(org.hamcrest.Matchers.nullValue()));
        org.junit.jupiter.api.Assertions.assertNull(
                jdbc.queryForObject("SELECT push_day FROM inventory_batch WHERE batch_id=?", java.sql.Date.class, batchId));
    }

    private int store(String name) {
        jdbc.update("INSERT INTO store(name) VALUES (?)", name);
        return jdbc.queryForObject("SELECT MAX(store_id) FROM store", Integer.class);
    }

    private User active(String email, int storeId) { return active(email, "STORE_ADMIN", storeId); }

    private User active(String email, String role, Integer storeId) {
        User user = users.createPendingUser("Catalog Test", email, role, storeId,
                passwords.encode("TestPassword1!"), null);
        jdbc.update("UPDATE app_user SET status='ACTIVE',email_verified_at=? WHERE user_id=?",
                Timestamp.from(Instant.now()), user.id());
        return users.findById(user.id());
    }

    private String token(User user) { return auth.token(user).accessToken(); }

    private int createCategory(String name) throws Exception {
        String response = mvc.perform(post("/api/categories").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(java.util.Map.of("name", name, "status", "ACTIVE"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("id").asInt();
    }

    private int createBatch(int productId, java.time.LocalDate expiryDate, int quantity) throws Exception {
        var request = new java.util.LinkedHashMap<String, Object>();
        request.put("receivedAt", "2026-10-01T10:00:00Z");
        if (expiryDate != null) request.put("expiryDate", expiryDate.toString());
        request.put("initialQuantity", quantity);
        String body = json.writeValueAsString(request);
        String response = mvc.perform(post("/api/products/{id}/batches", productId).header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("id").asInt();
    }

    private int createProduct(String ignoredLegacySku, String name, boolean requiresExpiry) throws Exception {
        String body = productBody(ignoredLegacySku, name, null, "each", requiresExpiry, 1, 1, "ACTIVE", null);
        String response = mvc.perform(post("/api/products").header("Authorization", "Bearer " + storeAdminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("id").asInt();
    }

    private String productBody(String ignoredLegacySku, String name, Integer categoryId, String unit, boolean requiresExpiry,
            int sellingPrice, int costPrice, String status, Boolean confirmSimilarName) throws Exception {
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("name", name);
        if (categoryId != null) body.put("categoryId", categoryId);
        body.put("unit", unit);
        body.put("requiresExpiry", requiresExpiry);
        body.put("sellingPrice", sellingPrice);
        body.put("costPrice", costPrice);
        body.put("status", status);
        if (confirmSimilarName != null) body.put("confirmSimilarName", confirmSimilarName);
        return json.writeValueAsString(body);
    }
}
