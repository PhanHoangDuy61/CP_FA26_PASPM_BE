package vn.edu.fpt.paspm.storefront.cart;

import vn.edu.fpt.paspm.storefront.checkout.OrderFixture;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.edu.fpt.paspm.auth.AuthService;
import vn.edu.fpt.paspm.user.UserRepository;
import vn.edu.fpt.paspm.utility.UtilityTimeZone;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:f10cart;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.flyway.enabled=true",
        "paspm.jwt-secret=01234567890123456789012345678901",
        "paspm.otp-secret=test-only-otp-key-with-at-least-thirty-two-bytes",
        "paspm.bootstrap-email=", "paspm.bootstrap-password=",
        "paspm.layout.max-blocks-by-zone.BUNDLE=10", "paspm.layout.max-products-by-zone.BUNDLE=30",
        "paspm.layout.max-blocks-by-zone.CROSS_SELL=10", "paspm.layout.max-products-by-zone.CROSS_SELL=30",
        "paspm.layout.max-blocks-by-zone.FBT=10", "paspm.layout.max-products-by-zone.FBT=30",
        "paspm.layout.max-blocks-by-zone.BANNER=10", "paspm.layout.max-products-by-zone.BANNER=30"
})
@AutoConfigureMockMvc
class CartIntegrationTest {
    @Autowired org.springframework.context.ApplicationContext applicationContext;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuthService auth;
    @Autowired UserRepository users;
    @Autowired UtilityTimeZone timeZone;
    @Autowired ObjectMapper json;

    private int storeId;
    private String base;
    private String customer;

    @BeforeEach
    void setUp() {
        var slug = "cart-" + UUID.randomUUID();
        storeId = store(slug, "ACTIVE");
        base = url(slug);
        customer = token("END_CUSTOMER", null);
    }

    @Test
    void customerCheckoutOrderListReturnsEmptyArray() throws Exception {
        String url = base.substring(0, base.length() - "/cart".length()) + "/checkout/orders";
        mvc.perform(get(url).header("Authorization", "Bearer " + customer))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void storeCheckoutOrderListReturnsEmptyArray() throws Exception {
        mvc.perform(get("/api/store/orders").header("Authorization", "Bearer " + token("STORE_ADMIN", storeId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void storeCheckoutOrderListWithStatusReturnsEmptyArray() throws Exception {
        mvc.perform(get("/api/store/orders").param("status", "PENDING_PAYMENT")
                .header("Authorization", "Bearer " + token("STORE_ADMIN", storeId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void storeReconciliationListReturnsEmptyArray() throws Exception {
        mvc.perform(get("/api/store/payments/reconciliation")
                .header("Authorization", "Bearer " + token("STORE_ADMIN", storeId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void systemReconciliationListReturnsEmptyArray() throws Exception {
        mvc.perform(get("/api/system/payments/reconciliation")
                .header("Authorization", "Bearer " + token("SYSTEM_ADMIN", null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void storeReconciliationOrdersNewestFirstAndExcludesOtherStores() throws Exception {
        int other = store("reconcile-" + UUID.randomUUID(), "ACTIVE");
        String hash = "0".repeat(64);
        jdbc.update("INSERT INTO sepay_webhook_event(store_id,direction,amount,payload_sha256,received_at) VALUES (?, 'INCOMING', 10, ?, ?)", storeId, hash, java.sql.Timestamp.valueOf("2026-01-01 00:00:00"));
        jdbc.update("INSERT INTO sepay_webhook_event(store_id,direction,amount,payload_sha256,received_at) VALUES (?, 'INCOMING', 20, ?, ?)", storeId, hash, java.sql.Timestamp.valueOf("2026-01-02 00:00:00"));
        jdbc.update("INSERT INTO sepay_webhook_event(store_id,direction,amount,payload_sha256,received_at) VALUES (?, 'INCOMING', 30, ?, ?)", other, hash, java.sql.Timestamp.valueOf("2026-01-03 00:00:00"));
        mvc.perform(get("/api/store/payments/reconciliation")
                .header("Authorization", "Bearer " + token("STORE_ADMIN", storeId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].amount").value(20)).andExpect(jsonPath("$[1].amount").value(10));
    }

    @Test
    void virtualCartAndNoOpClearCreateNoRows() throws Exception {
        call(get(base)).andExpect(status().isOk()).andExpect(jsonPath("$.cartId").doesNotExist())
                .andExpect(jsonPath("$.version").value(0)).andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.subtotal").value(0)).andExpect(jsonPath("$.updatedAt").doesNotExist());
        call(delete(base).header("If-Match", tag(0))).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0));
        assertEquals(0, count("shopping_cart"));
        assertEquals(0, count("storefront_event"));
    }

    @Test
    void ordinaryLinesUseCurrentPriceAndRecordExactlyOneEventPerChange() throws Exception {
        int product = product(storeId, false);
        batch(product, 10, "ACTIVE", null);
        add(product, 2, 0).andExpect(status().isOk()).andExpect(jsonPath("$.subtotal").value(20));
        long item = line();
        add(product, 1, 1).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].quantity").value(3));
        jdbc.update("UPDATE product SET selling_price=12.25 WHERE product_id=?", product);
        call(get(base)).andExpect(status().isOk()).andExpect(jsonPath("$.subtotal").value(36.75))
                .andExpect(jsonPath("$.version").value(2));
        quantity(item, 3, 2).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        quantity(item, 4, 2).andExpect(status().isOk()).andExpect(jsonPath("$.subtotal").value(49));
        call(delete(base + "/items/" + item).header("If-Match", tag(3))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        add(product, 1, 4).andExpect(status().isOk());
        call(delete(base).header("If-Match", tag(5))).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(6)).andExpect(jsonPath("$.subtotal").value(0));
        call(delete(base).header("If-Match", tag(6))).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(6));
        assertEquals(1, count("shopping_cart"));
        assertEquals(0, count("shopping_cart_item"));
        assertEquals(List.of("ITEM_ADDED", "ITEM_ADDED", "ITEM_QUANTITY_CHANGED", "ITEM_REMOVED",
                "ITEM_ADDED", "CART_CLEARED"), jdbc.queryForList(
                "SELECT event_type FROM storefront_event WHERE store_id=? ORDER BY event_id", String.class, storeId));
        assertEquals(10, jdbc.queryForObject("SELECT remaining_quantity FROM inventory_batch WHERE product_id=?",
                Integer.class, product));
    }

    @Test
    void validatesVersionAndStrictBodyBeforeAnyChange() throws Exception {
        int product = product(storeId, false);
        batch(product, 10, "ACTIVE", null);
        String body = item(product, 1);
        call(post(base + "/items").contentType("application/json").content(body))
                .andExpect(status().isBadRequest());
        for (String invalid : List.of("*", "0", "W/\"0\"", "\"0\", \"1\"", "\"-1\"", "\"9223372036854775808\"")) {
            call(post(base + "/items").header("If-Match", invalid).contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        for (String invalid : List.of("{\"productId\":"+product+",\"quantity\":1.5}", "{\"productId\":"+product+",\"quantity\":\"1\"}",
                "{\"productId\":"+product+",\"quantity\":1,\"storeId\":1}", item(product, 0))) {
            call(post(base + "/items").header("If-Match", tag(0)).contentType("application/json").content(invalid))
                    .andExpect(status().isBadRequest());
        }
        assertEquals(0, count("shopping_cart"));
        add(product, 1, 0).andExpect(status().isOk());
        add(product, 1, 0).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_VERSION_CONFLICT"));
        call(delete(base).header("If-Match", tag(0))).andExpect(status().isConflict());
        assertEquals(1, count("storefront_event"));
    }

    @Test
    void enforcesRoleAndIsolatesStoreAndCustomer() throws Exception {
        int product = product(storeId, false);
        batch(product, 8, "ACTIVE", null);
        mvc.perform(get(base)).andExpect(status().isUnauthorized());
        mvc.perform(post(base + "/items")).andExpect(status().isUnauthorized());
        mvc.perform(get(base).header("Authorization", "Bearer " + token("STORE_ADMIN", storeId)))
                .andExpect(status().isForbidden());
        mvc.perform(post(base + "/items").header("Authorization", "Bearer " + token("STORE_ADMIN", storeId)))
                .andExpect(status().isForbidden());
        String other = "cart-" + UUID.randomUUID();
        int otherStore = store(other, "ACTIVE");
        int foreign = product(otherStore, false);
        batch(foreign, 10, "ACTIVE", null);
        add(foreign, 1, 0).andExpect(status().isNotFound());
        add(foreign, 1, 9).andExpect(status().isNotFound());
        add(product, 1, 0).andExpect(status().isOk());
        long item = line();
        call(get(url(other))).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(0));
        call(post(url(other) + "/items").header("If-Match", tag(0)).contentType("application/json")
                .content(item(foreign, 2))).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        call(delete(url(other) + "/items/" + item).header("If-Match", tag(1))).andExpect(status().isNotFound());
        call(delete(url(other) + "/items/" + item).header("If-Match", tag(0))).andExpect(status().isNotFound());
        String anotherCustomer = token("END_CUSTOMER", null);
        mvc.perform(delete(base + "/items/" + item).header("If-Match", tag(0))
                .header("Authorization", "Bearer " + anotherCustomer)).andExpect(status().isNotFound());
        jdbc.update("UPDATE store SET status='INACTIVE' WHERE store_id=?", storeId);
        call(get(base)).andExpect(status().isNotFound());
        call(delete(base).header("If-Match", tag(1))).andExpect(status().isNotFound());
    }

    @Test
    void sellableStockUsesStoreDateAndStaleLinesCanBeReduced() throws Exception {
        int product = product(storeId, true);
        LocalDate today = timeZone.today();
        batch(product, 2, "ACTIVE", today);
        batch(product, 40, "ACTIVE", today.minusDays(1));
        batch(product, 40, "BLOCKED", today.plusDays(1));
        batch(product, 40, "ACTIVE", null);
        add(product, 3, 0).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_SELLABLE_STOCK"));
        add(product, 2, 0).andExpect(status().isOk());
        long item = line();
        quantity(item, 3, 1).andExpect(status().isConflict());
        jdbc.update("UPDATE inventory_batch SET remaining_quantity=0 WHERE product_id=? AND expiry_date=?", product, today);
        call(get(base)).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].state").value("OUT_OF_STOCK"));
        int adminId = users.createPendingUser("Cart test admin", UUID.randomUUID() + "@example.test",
                "STORE_ADMIN", storeId, null, null).id();
        jdbc.update("UPDATE product SET status='INACTIVE', deleted_at=CURRENT_TIMESTAMP, deleted_by=? WHERE product_id=?",
                adminId, product);
        add(product, 1, 1).andExpect(status().isNotFound());
        quantity(item, 3, 1).andExpect(status().isNotFound());
        quantity(item, 1, 1).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(1))
                .andExpect(jsonPath("$.items[0].state").value("NO_LONGER_AVAILABLE"))
                .andExpect(jsonPath("$.items[0].name").doesNotExist()).andExpect(jsonPath("$.subtotal").doesNotExist());
        call(delete(base + "/items/" + item).header("If-Match", tag(2))).andExpect(status().isOk());
    }

    @Test
    void singleItemWritesAtSellableStockBoundaryRejectTheEntireExcess() throws Exception {
        int product = product(storeId, false);
        batch(product, 8, "ACTIVE", null);
        add(product, 5, 0).andExpect(status().isOk());
        add(product, 4, 1).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_SELLABLE_STOCK"));
        call(get(base)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.items[0].quantity").value(5));
        add(product, 3, 1).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(8));
        long item = line();
        quantity(item, 5, 2).andExpect(status().isOk());
        quantity(item, 9, 3).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_SELLABLE_STOCK"));
        call(get(base)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.items[0].quantity").value(5));
        quantity(item, 8, 3).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.items[0].quantity").value(8));
        assertEquals(4, count("storefront_event"));
    }

    @Test
    void cartCapAppliesAfterMergingQuantities() throws Exception {
        int product = product(storeId, false);
        batch(product, 150, "ACTIVE", null);
        add(product, 100, 0).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_QUANTITY_LIMIT"));
        add(product, 98, 0).andExpect(status().isOk());
        quantity(line(), 99, 1).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(99));
        add(product, 1, 2).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_QUANTITY_LIMIT"));
        quantity(line(), 100, 2).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_QUANTITY_LIMIT"));
        quantity(line(), 98, 2).andExpect(status().isOk());
        add(product, 1, 3).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(99));
        call(get(base)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.items[0].quantity").value(99));
        assertEquals(4, count("storefront_event"));
    }

    @Test
    void concurrentFirstWritesWithSameVersionProduceOneChange() throws Exception {
        int product = product(storeId, false);
        batch(product, 10, "ACTIVE", null);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        Callable<Integer> write = () -> {
            ready.countDown();
            assertTrue(start.await(10, TimeUnit.SECONDS));
            return add(product, 1, 0).andReturn().getResponse().getStatus();
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(write);
            var b = pool.submit(write);
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            assertEquals(List.of(200, 409), java.util.stream.Stream.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS))
                    .sorted().toList());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, count("shopping_cart"));
        assertEquals(1, count("shopping_cart_item"));
        assertEquals(1, count("storefront_event"));
    }

    @Test
    void manualBundleAddsOnlyAvailableRoomAndKeepsOrdinaryLines() throws Exception {
        int stocked = product(storeId, false);
        int out = product(storeId, false);
        int capped = product(storeId, false);
        int hidden = product(storeId, false);
        batch(stocked, 2, "ACTIVE", null);
        batch(capped, 110, "ACTIVE", null);
        Block block = activeBlock(List.of(stocked, out, capped, hidden));
        jdbc.update("UPDATE product SET status='INACTIVE' WHERE product_id=?", hidden);
        add(stocked, 1, 0).andExpect(status().isOk());
        add(capped, 99, 1).andExpect(status().isOk());
        String key = bundleKey();
        assertFalse(key.contains("="));
        bundle(key, 2).andExpect(status().isOk())
                .andExpect(jsonPath("$.cart.version").value(3))
                .andExpect(jsonPath("$.cart.items.length()").value(2))
                .andExpect(jsonPath("$.cart.items[0].quantity").value(2))
                .andExpect(jsonPath("$.cart.items[0].addedFromBundle").value(true))
                .andExpect(jsonPath("$.components.length()").value(4))
                .andExpect(jsonPath("$.components[0].productId").value(stocked))
                .andExpect(jsonPath("$.components[0].requested").value(1))
                .andExpect(jsonPath("$.components[0].added").value(1))
                .andExpect(jsonPath("$.components[1].added").value(0))
                .andExpect(jsonPath("$.components[2].added").value(0))
                .andExpect(jsonPath("$.components[3].added").value(0));
        assertBundleEvent(block, "BUNDLE_ADDED", "MANUAL", 1, null);
        call(get(base)).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(2));
        assertEquals(2, jdbc.queryForObject("SELECT remaining_quantity FROM inventory_batch WHERE product_id=?",
                Integer.class, stocked));
    }

    @Test
    void historicalSingletonIsNotPurchasableButItsProductCanStillBePurchased() throws Exception {
        int productId = product(storeId, false);
        batch(productId, 10, "ACTIVE", null);
        Block block = activeBlock(List.of(productId));
        String historicalKey = vn.edu.fpt.paspm.storefront.LegacyBundleTestKey.encode(applicationContext, storeId, block.campaign(), block.layout());
        var home = json.readTree(mvc.perform(get(base.substring(0, base.length() - "/cart".length()) + "/home"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertFalse(home.path("zones").findValuesAsText("name").contains("BUNDLE"));
        bundle(historicalKey, 0).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BUNDLE_UNAVAILABLE"));
        var member = java.util.Map.of("zone", "BUNDLE", "blockNo", 1, "productId", productId);
        // A repeated Product in historical revision bytes does not count as two products.
        String duplicateBytes = json.writeValueAsString(List.of(member, member));
        jdbc.update("UPDATE storefront_layout_revision SET placements_json=? WHERE layout_id=? AND version=1",
                duplicateBytes, block.layout());
        bundle(historicalKey, 0).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BUNDLE_UNAVAILABLE"));
        assertEquals(json.valueToTree(List.of(member, member)),
                applicationContext.getBean(vn.edu.fpt.paspm.utility.UtilitySettingsRepository.class).read(
                        jdbc.queryForObject("SELECT placements_json FROM storefront_layout_revision WHERE layout_id=?",
                                String.class, block.layout()), com.fasterxml.jackson.databind.JsonNode.class));
        assertEquals(0, count("storefront_event"));
        call(post(base + "/items").header("If-Match", tag(0)).contentType("application/json")
                .content("{\"productId\":" + productId + ",\"quantity\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].productId").value(productId));
    }

    @Test
    void allSkippedStillCommitsOneRejectionAndLeavesVirtualCartUnchanged() throws Exception {
        int one = product(storeId, false);
        int two = product(storeId, false);
        Block block = activeBlock(List.of(one, two));
        String key = bundleKey();
        bundle(key, 0).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BUNDLE_ADD_REJECTED"))
                .andExpect(jsonPath("$.components.length()").value(2))
                .andExpect(jsonPath("$.components[0].productId").value(one))
                .andExpect(jsonPath("$.components[0].added").value(0))
                .andExpect(jsonPath("$.components[1].productId").value(two))
                .andExpect(jsonPath("$.components[1].added").value(0));
        assertBundleEvent(block, "BUNDLE_ADD_REJECTED", "MANUAL", 0, "BUNDLE_ADD_REJECTED");
        call(get(base)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(0));
        assertEquals(0, count("shopping_cart"));
        assertEquals(0, count("shopping_cart_item"));
    }

    @Test
    void oneOrMoreReadyRecommendationsMakeTheBundleMinedEvenWithMissingPlacementProvenance() throws Exception {
        int one = product(storeId, false);
        int two = product(storeId, false);
        batch(one, 10, "ACTIVE", null);
        batch(two, 10, "ACTIVE", null);
        Block block = activeBlock(List.of(one, two));
        recommendation(block, List.of(one, two), 1);
        recommendation(block, List.of(one, two), 20); // Approved but not currently ready.
        String key = bundleKey();
        bundle(key, 0).andExpect(status().isOk()).andExpect(jsonPath("$.cart.items[0].addedFromBundle").value(true));
        assertBundleEvent(block, "BUNDLE_ADDED", "MINED", 2, null);
        recommendation(block, List.of(one, two), 1);
        bundle(key, 1).andExpect(status().isOk());
        assertEquals(List.of("MINED", "MINED"), jdbc.queryForList("""
                SELECT bundle_origin FROM storefront_event WHERE store_id=? ORDER BY event_id
                """, String.class, storeId));
    }

    @Test
    void invalidForeignAndStaleKeysAndInvalidRequestsRecordNoEvent() throws Exception {
        int one = product(storeId, false);
        int two = product(storeId, false);
        Block block = activeBlock(List.of(one, two));
        String key = bundleKey();
        String other = "cart-" + UUID.randomUUID();
        store(other, "ACTIVE");
        call(bundleRequest(url(other), key, 0)).andExpect(status().isNotFound());
        bundle("forged", 0).andExpect(status().isNotFound());
        String tampered = (key.startsWith("A") ? "B" : "A") + key.substring(1);
        bundle(tampered, 0).andExpect(status().isNotFound());
        mvc.perform(bundleRequest(base, key, 0)).andExpect(status().isUnauthorized());
        mvc.perform(bundleRequest(base, key, 0).header("Authorization", "Bearer " + token("STORE_ADMIN", storeId)))
                .andExpect(status().isForbidden());
        call(post(base + "/bundles").contentType("application/json").content("{\"bundleKey\":\"" + key + "\"}"))
                .andExpect(status().isBadRequest());
        for (String body : List.of("{}", "{\"bundleKey\":42}",
                "{\"bundleKey\":\"" + key + "\",\"bundleQuantity\":2}")) {
            call(post(base + "/bundles").header("If-Match", tag(0)).contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        jdbc.update("UPDATE storefront_layout SET version=2 WHERE layout_id=?", block.layout());
        bundle(key, 0).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BUNDLE_UNAVAILABLE"));
        assertEquals(0, count("storefront_event"));
        assertEquals(0, count("shopping_cart"));
    }

    @Test
    void simultaneousBundleWritesWithSameCartVersionCommitOnlyOneEvent() throws Exception {
        int one = product(storeId, false);
        int two = product(storeId, false);
        batch(one, 10, "ACTIVE", null);
        batch(two, 10, "ACTIVE", null);
        Block block = activeBlock(List.of(one, two));
        String key = bundleKey();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        Callable<org.springframework.mock.web.MockHttpServletResponse> write = () -> {
            ready.countDown();
            assertTrue(start.await(10, TimeUnit.SECONDS));
            return bundle(key, 0).andReturn().getResponse();
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(write);
            var b = pool.submit(write);
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            var responses = List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
            assertEquals(List.of(200, 409), responses.stream().map(r -> r.getStatus()).sorted().toList());
            var conflict = responses.stream().filter(r -> r.getStatus() == 409).findFirst().orElseThrow();
            assertEquals("CART_VERSION_CONFLICT", json.readTree(conflict.getContentAsString()).path("code").asText());
        } finally {
            pool.shutdownNow();
        }
        assertBundleEvent(block, "BUNDLE_ADDED", "MANUAL", 2, null);
        assertEquals(1, count("shopping_cart"));
        assertEquals(2, count("shopping_cart_item"));
    }

    @Test
    void bundleDiscountIsAllocatedExactlyAndRevokedWhenAGroupBecomesIncomplete() throws Exception {
        int first = product(storeId, false);
        int second = product(storeId, false);
        jdbc.update("UPDATE product SET selling_price=20 WHERE product_id=?", second);
        batch(first, 10, "ACTIVE", null);
        batch(second, 10, "ACTIVE", null);
        Block block = activeBlock(List.of(first, second));
        bundlePromotion(block, "30.00", "24.00");

        String slug = jdbc.queryForObject("SELECT slug FROM store WHERE store_id=?", String.class, storeId);
        mvc.perform(get("/api/storefront/" + slug + "/home")).andExpect(status().isOk())
                .andExpect(jsonPath("$.zones[0].placements[0].promotion.referencePrice").value(30))
                .andExpect(jsonPath("$.zones[0].placements[0].promotion.promotionalPrice").value(24));

        String key = bundleKey();
        bundle(key, 0).andExpect(status().isOk())
                .andExpect(jsonPath("$.cart.subtotal").value(24))
                .andExpect(jsonPath("$.cart.savings").value(6))
                .andExpect(jsonPath("$.cart.items[0].discountAmount").value(2))
                .andExpect(jsonPath("$.cart.items[1].discountAmount").value(4));
        bundle(key, 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.cart.subtotal").value(48))
                .andExpect(jsonPath("$.cart.savings").value(12));

        long firstLine = jdbc.queryForObject(
                "SELECT item_id FROM shopping_cart_item WHERE store_id=? AND product_id=?",
                Long.class, storeId, first);
        quantity(firstLine, 1, 2).andExpect(status().isOk())
                .andExpect(jsonPath("$.savings").value(6))
                .andExpect(jsonPath("$.subtotal").value(44));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM shopping_cart_bundle_group
                WHERE store_id=? AND cart_id=? AND complete=TRUE
                """, Integer.class, storeId, cartId()));
        jdbc.update("UPDATE campaign_promotion SET ends_at=? WHERE store_id=? AND campaign_id=?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(1)), storeId, block.campaign());
        mvc.perform(get("/api/storefront/" + slug + "/home")).andExpect(status().isOk())
                .andExpect(jsonPath("$.zones[0].placements[0].promotion").doesNotExist());

        long secondLine = jdbc.queryForObject(
                "SELECT item_id FROM shopping_cart_item WHERE store_id=? AND product_id=?",
                Long.class, storeId, second);
        call(delete(base + "/items/" + secondLine).header("If-Match", tag(3)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.savings").value(0))
                .andExpect(jsonPath("$.subtotal").value(10));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM shopping_cart_bundle_group
                WHERE store_id=? AND cart_id=? AND complete=TRUE
                """, Integer.class, storeId, cartId()));
    }

    @Test
    void partialBundleDoesNotBecomeDiscountEligibleAfterMissingComponentIsAddedSeparately() throws Exception {
        int stocked = product(storeId, false);
        int initiallyMissing = product(storeId, false);
        batch(stocked, 5, "ACTIVE", null);
        Block block = activeBlock(List.of(stocked, initiallyMissing));
        bundlePromotion(block, "20.00", "15.00");

        bundle(bundleKey(), 0).andExpect(status().isOk())
                .andExpect(jsonPath("$.cart.savings").value(0))
                .andExpect(jsonPath("$.components[0].added").value(1))
                .andExpect(jsonPath("$.components[1].added").value(0));
        batch(initiallyMissing, 5, "ACTIVE", null);
        add(initiallyMissing, 1, 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.savings").value(0))
                .andExpect(jsonPath("$.subtotal").value(20));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM shopping_cart_bundle_group
                WHERE store_id=? AND cart_id=? AND complete=TRUE
                """, Integer.class, storeId, cartId()));
    }

    @Test void unavailableFirstKeepsSubtotalUnknownAndLaterSavings() throws Exception {
        mixedAvailability(false, 1);
    }

    @Test void unavailableLastKeepsSubtotalUnknownAndEarlierSavings() throws Exception {
        mixedAvailability(true, 1);
    }

    @Test void twoUnavailableLinesKeepSubtotalUnknown() throws Exception {
        mixedAvailability(false, 2);
    }

    private void mixedAvailability(boolean availableFirst, int unavailableCount) throws Exception {
        int promoted = product(storeId, false);
        batch(promoted, 10, "ACTIVE", null);
        Block block = activeBlock(List.of(promoted));
        jdbc.update("UPDATE layout_placement SET zone='PROMOTION' WHERE store_id=? AND layout_id=?",
                storeId, block.layout());
        productPromotion(block, promoted, "10.00", "8.00", Instant.now().minusSeconds(60),
                Instant.now().plusSeconds(3600));
        int version = 0;
        if (availableFirst) add(promoted, 2, version++).andExpect(status().isOk());
        for (int i = 0; i < unavailableCount; i++) {
            int id = product(storeId, false);
            batch(id, 2, "ACTIVE", null);
            add(id, 1, version++).andExpect(status().isOk());
        }
        if (!availableFirst) add(promoted, 2, version).andExpect(status().isOk());
        jdbc.update("UPDATE product SET status='INACTIVE' WHERE store_id=? AND product_id<>?", storeId, promoted);
        var result = call(get(base)).andExpect(status().isOk())
                .andExpect(jsonPath("$.subtotal").doesNotExist())
                .andExpect(jsonPath("$.savings").value(4))
                .andExpect(jsonPath("$.items.length()").value(unavailableCount + 1));
        for (int i = 0; i <= unavailableCount; i++) {
            boolean available = i == (availableFirst ? 0 : unavailableCount);
            result.andExpect(jsonPath("$.items[" + i + "].state").value(available ? "AVAILABLE" : "NO_LONGER_AVAILABLE"));
        }
    }

    @Test
    void productPromotionDiscountsOnlyAtTheCurrentActiveCampaignPrice() throws Exception {
        int promoted = product(storeId, false);
        batch(promoted, 10, "ACTIVE", null);
        Block block = activeBlock(List.of(promoted));
        jdbc.update("UPDATE layout_placement SET zone='PROMOTION' WHERE store_id=? AND layout_id=?",
                storeId, block.layout());
        productPromotion(block, promoted, "10.00", "8.00", Instant.now().minusSeconds(60),
                Instant.now().plusSeconds(3600));

        add(promoted, 2, 0).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].discountAmount").value(4))
                .andExpect(jsonPath("$.items[0].lineTotal").value(16))
                .andExpect(jsonPath("$.savings").value(4))
                .andExpect(jsonPath("$.originalSubtotal").value(20))
                .andExpect(jsonPath("$.subtotal").value(16));
    }

    @Test
    void expiredProductPromotionIsHiddenAndDoesNotDiscountStorefrontCart() throws Exception {
        int promoted = product(storeId, false);
        batch(promoted, 10, "ACTIVE", null);
        Block block = activeBlock(List.of(promoted));
        jdbc.update("UPDATE layout_placement SET zone='PROMOTION' WHERE store_id=? AND layout_id=?",
                storeId, block.layout());
        Instant now = Instant.now();
        productPromotion(block, promoted, "10.00", "8.00", now.minusSeconds(120), now.minusSeconds(60));
        String slug = jdbc.queryForObject("SELECT slug FROM store WHERE store_id=?", String.class, storeId);

        mvc.perform(get("/api/storefront/" + slug + "/products/" + promoted))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sellingPrice").value(10))
                .andExpect(jsonPath("$.promotion").doesNotExist());
        add(promoted, 1, 0).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].discountAmount").value(0))
                .andExpect(jsonPath("$.savings").value(0))
                .andExpect(jsonPath("$.subtotal").value(10));
    }

    @Test
    void checkoutQuoteCreatesIdempotentOrderAndProtectsReservedBatchQuantity() throws Exception {
        int product = product(storeId, false);
        batch(product, 5, "ACTIVE", null);
        add(product, 2, 0).andExpect(status().isOk()).andExpect(jsonPath("$.subtotal").value(20));
        String checkoutUrl = base.substring(0, base.length() - "/cart".length()) + "/checkout";
        String quoteBody = mvc.perform(post(checkoutUrl + "/quotes").header("Authorization", "Bearer " + customer))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.totalAmount").value(20))
                .andReturn().getResponse().getContentAsString();
        long quoteId = json.readTree(quoteBody).path("quoteId").asLong();
        String orderBody = OrderFixture.body(quoteId);

        var first = mvc.perform(post(checkoutUrl + "/orders").header("Authorization", "Bearer " + customer)
                        .header("Idempotency-Key", "order-1").contentType("application/json").content(orderBody))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.fulfillmentStatus").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.paymentStatus").value("UNPAID")).andExpect(jsonPath("$.totalAmount").value(20))
                .andReturn().getResponse().getContentAsString();
        long orderId = json.readTree(first).path("orderId").asLong();
        String storeAdmin = token("STORE_ADMIN", storeId);
        mvc.perform(get(checkoutUrl + "/orders").header("Authorization", "Bearer " + customer))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].orderId").value(orderId));
        mvc.perform(get("/api/store/orders").header("Authorization", "Bearer " + storeAdmin))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].orderId").value(orderId));
        mvc.perform(get("/api/store/orders").param("status", "PENDING_PAYMENT")
                .header("Authorization", "Bearer " + storeAdmin))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].orderId").value(orderId));
        int foreignStore = store("other-" + UUID.randomUUID(), "ACTIVE");
        mvc.perform(get("/api/store/orders").header("Authorization", "Bearer " + token("STORE_ADMIN", foreignStore)))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        mvc.perform(post(checkoutUrl + "/orders").header("Authorization", "Bearer " + customer)
                        .header("Idempotency-Key", "order-1").contentType("application/json").content(orderBody))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.orderId").value(orderId));
        mvc.perform(post(checkoutUrl + "/orders").header("Authorization", "Bearer " + customer)
                        .header("Idempotency-Key", "order-2").contentType("application/json").content(orderBody))
                .andExpect(status().isConflict());
        assertEquals(5, jdbc.queryForObject("SELECT remaining_quantity FROM inventory_batch WHERE product_id=?",
                Integer.class, product));
        assertEquals(2, jdbc.queryForObject("""
                SELECT SUM(quantity) FROM inventory_reservation_batch rb
                JOIN inventory_reservation r ON r.reservation_id=rb.reservation_id
                WHERE r.order_id=? AND r.status='HELD'
                """, Integer.class, orderId));

        int adminStoreTokenId = users.createPendingUser("Store Admin", UUID.randomUUID() + "@example.test",
                "STORE_ADMIN", storeId, null, null).id();
        jdbc.update("UPDATE app_user SET status='ACTIVE',email_verified_at=CURRENT_TIMESTAMP WHERE user_id=?",
                adminStoreTokenId);
        String admin = auth.token(users.findById(adminStoreTokenId)).accessToken();
        mvc.perform(patch("/api/inventory-batches/"
                        + jdbc.queryForObject("SELECT batch_id FROM inventory_batch WHERE product_id=?",
                                Integer.class, product))
                        .header("Authorization", "Bearer " + admin).contentType("application/json")
                        .content("{\"remainingQuantity\":1}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVENTORY_BATCH_RESERVED"));

        long version = 0;
        for (String step : List.of("PREPARING", "READY")) {
            mvc.perform(patch("/api/store/orders/" + orderId + "/status").header("Authorization", "Bearer " + admin)
                            .header("Idempotency-Key", "order-" + step).contentType("application/json")
                            .content("{\"expectedVersion\":" + version++ + ",\"status\":\"" + step + "\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.fulfillmentStatus").value(step))
                    .andExpect(jsonPath("$.paymentStatus").value("UNPAID"));
        }
        for (int replay = 0; replay < 2; replay++) {
            mvc.perform(patch("/api/store/orders/" + orderId + "/status").header("Authorization", "Bearer " + admin)
                            .header("Idempotency-Key", "order-completed").contentType("application/json")
                            .content("{\"expectedVersion\":2,\"status\":\"COMPLETED\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.fulfillmentStatus").value("COMPLETED"))
                    .andExpect(jsonPath("$.paymentStatus").value("PAID"));
        }
        assertEquals(3, jdbc.queryForObject("SELECT remaining_quantity FROM inventory_batch WHERE product_id=?",
                Integer.class, product));
        assertEquals("CONSUMED", jdbc.queryForObject("""
                SELECT status FROM inventory_reservation WHERE store_id=? AND order_id=?
                """, String.class, storeId, orderId));
        assertEquals(1, count("sales_transaction"));
        assertEquals(20, jdbc.queryForObject("SELECT total_amount FROM sales_transaction WHERE source_order_id=?",
                BigDecimal.class, Long.toString(orderId)).doubleValue());
    }

    @Test
    void changedCartVersionCannotCreateAnOrderFromAnOldQuote() throws Exception {
        int firstProduct = product(storeId, false);
        int secondProduct = product(storeId, false);
        batch(firstProduct, 5, "ACTIVE", null);
        batch(secondProduct, 5, "ACTIVE", null);
        add(firstProduct, 1, 0).andExpect(status().isOk());
        String checkoutUrl = base.substring(0, base.length() - "/cart".length()) + "/checkout";
        String quoteBody = mvc.perform(post(checkoutUrl + "/quotes").header("Authorization", "Bearer " + customer))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long quoteId = json.readTree(quoteBody).path("quoteId").asLong();
        add(secondProduct, 1, 1).andExpect(status().isOk());
        mvc.perform(post(checkoutUrl + "/orders").header("Authorization", "Bearer " + customer)
                        .header("Idempotency-Key", "stale-order").contentType("application/json")
                        .content(OrderFixture.body(quoteId)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHECKOUT_QUOTE_STALE"));
        assertEquals(0, count("customer_order"));
    }

    @Test
    void checkoutRequiresReconfirmationWhenLinePricesChangeAtTheSameTotal() throws Exception {
        int first = product(storeId, false);
        int second = product(storeId, false);
        batch(first, 5, "ACTIVE", null);
        batch(second, 5, "ACTIVE", null);
        add(first, 1, 0).andExpect(status().isOk());
        add(second, 1, 1).andExpect(status().isOk());

        String checkoutUrl = base.substring(0, base.length() - "/cart".length()) + "/checkout";
        String quoteBody = mvc.perform(post(checkoutUrl + "/quotes").header("Authorization", "Bearer " + customer))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.totalAmount").value(20))
                .andReturn().getResponse().getContentAsString();
        long quoteId = json.readTree(quoteBody).path("quoteId").asLong();
        jdbc.update("UPDATE product SET selling_price=11 WHERE store_id=? AND product_id=?", storeId, first);
        jdbc.update("UPDATE product SET selling_price=9 WHERE store_id=? AND product_id=?", storeId, second);

        mvc.perform(post(checkoutUrl + "/orders").header("Authorization", "Bearer " + customer)
                        .header("Idempotency-Key", "changed-line-prices").contentType("application/json")
                        .content(json.writeValueAsString(java.util.Map.of("quoteId", quoteId, "contact", OrderFixture.CONTACT))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHECKOUT_QUOTE_STALE"));
        assertEquals(0, count("customer_order"));
    }

    @Test
    void expiredReservationCannotCreatePaymentAttemptAndCommitsExpiry() throws Exception {
        int product = product(storeId, false);
        batch(product, 5, "ACTIVE", null);
        add(product, 2, 0).andExpect(status().isOk());
        String checkoutUrl = base.substring(0, base.length() - "/cart".length()) + "/checkout";
        String quoteBody = mvc.perform(post(checkoutUrl + "/quotes").header("Authorization", "Bearer " + customer))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long quoteId = json.readTree(quoteBody).path("quoteId").asLong();
        String orderBody = mvc.perform(post(checkoutUrl + "/orders").header("Authorization", "Bearer " + customer)
                        .header("Idempotency-Key", "expires-order").contentType("application/json")
                        .content(json.writeValueAsString(java.util.Map.of("quoteId", quoteId, "contact", OrderFixture.CONTACT))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long orderId = json.readTree(orderBody).path("orderId").asLong();
        var past = java.sql.Timestamp.from(Instant.now().minusSeconds(60));
        jdbc.update("UPDATE customer_order SET expires_at=? WHERE order_id=?", past, orderId);
        jdbc.update("UPDATE inventory_reservation SET expires_at=? WHERE order_id=?", past, orderId);
        mvc.perform(put("/api/store/payments/sepay/account").header("Authorization", "Bearer " + token("STORE_ADMIN", storeId))
                        .contentType("application/json")
                        .content("{\"bankCode\":\"TESTBANK\",\"accountNumber\":\"987654321\",\"accountName\":\"PASPM TEST\"}"))
                .andExpect(status().isOk());

        mvc.perform(post(checkoutUrl + "/orders/" + orderId + "/payment-attempts")
                        .header("Authorization", "Bearer " + customer).header("Idempotency-Key", "expired-attempt"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("SEPAY_DISABLED"));
        mvc.perform(get(checkoutUrl + "/orders/" + orderId + "/payment").header("Authorization", "Bearer " + customer))
                .andExpect(status().isOk());
        mvc.perform(get(checkoutUrl + "/orders/" + orderId).header("Authorization", "Bearer " + customer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fulfillmentStatus").value("EXPIRED"));
        assertEquals("EXPIRED", jdbc.queryForObject(
                "SELECT status FROM inventory_reservation WHERE order_id=?", String.class, orderId));
        assertEquals(0, count("payment_attempt"));
        assertEquals(0, count("sales_transaction"));
        assertConsumedCart();
    }

    private MockHttpServletRequestBuilder pickup(long quote, Object contact) throws Exception {
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("quoteId", quote);
        if (contact != null) body.put("contact", contact);
        return post(checkoutPath() + "/orders").header("Idempotency-Key", "pickup-key")
                .contentType("application/json").content(json.writeValueAsBytes(body));
    }

    @Test
    @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void validatesEveryContactFieldWithoutEchoingValues(org.springframework.boot.test.system.CapturedOutput logs) throws Exception {
        call(pickup(1, null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.fullName").exists())
                .andExpect(jsonPath("$.fieldErrors.email").exists())
                .andExpect(jsonPath("$.fieldErrors.phone").exists());
        for (var entry : java.util.Map.of(
                "fullName", java.util.List.of(" x ", "z".repeat(151)),
                "phone", java.util.List.of("090000000", "1234567890", "+840900000000", "09x0000000", "09000000000"),
                "email", java.util.List.of("private-marker", "bad@", "x".repeat(245) + "@example.test"),
                "note", java.util.List.of("x".repeat(501))).entrySet()) {
            for (String value : entry.getValue()) {
                var invalid = new java.util.HashMap<>(OrderFixture.CONTACT);
                invalid.put(entry.getKey(), value);
                call(pickup(1, invalid)).andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.fieldErrors." + entry.getKey()).isString())
                        .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(value))));
            }
        }
        assertFalse(logs.getAll().contains("private-marker"));
        for (var field : java.util.List.of("fullName", "phone", "email", "note")) {
            var invalid = new java.util.HashMap<String, Object>(OrderFixture.CONTACT);
            invalid.put(field, 123);
            call(pickup(1, invalid)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors." + field).isString());
        }
        var unknown = new java.util.HashMap<>(OrderFixture.CONTACT);
        unknown.put("address", "not accepted");
        call(pickup(1, unknown)).andExpect(status().isBadRequest());
        call(pickup(1, OrderFixture.CONTACT).content(json.writeValueAsBytes(
                java.util.Map.of("quoteId", 1, "contact", OrderFixture.CONTACT, "address", "not accepted"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void pickupSnapshotIsPrivateAndPartOfIdempotency(org.springframework.boot.test.system.CapturedOutput logs) throws Exception {
        int id = product(storeId, false);
        batch(id, 5, "ACTIVE", null);
        add(id, 1, 0).andExpect(status().isOk());
        long quote = quoteCart();
        var data = new java.util.HashMap<>(OrderFixture.CONTACT);
        data.put("fullName", "  XY  ");
        data.put("phone", "+84 900.000-000");
        data.put("email", "only-detail@example.test");
        data.put("note", "<b>plain</b>" + "n".repeat(488));
        String created = call(pickup(quote, data)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.contact").doesNotExist()).andReturn().getResponse().getContentAsString();
        long order = json.readTree(created).path("orderId").asLong();
        String list = checkoutPath() + "/orders";
        String detail = list + "/" + order;
        data.put("phone", "0900 000 000");
        data.put("fullName", "XY");
        call(pickup(quote, data)).andExpect(status().isCreated()).andExpect(jsonPath("$.orderId").value(order));
        for (var change : java.util.Map.of("note", "changed", "fullName", "Another", "phone", "0900000001",
                "email", "other@example.test").entrySet()) {
            var changed = new java.util.HashMap<>(data);
            changed.put(change.getKey(), change.getValue());
            call(pickup(quote, changed)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_CONFLICT"));
        }
        call(get(detail)).andExpect(status().isOk()).andExpect(jsonPath("$.contact.fullName").value("XY"))
                .andExpect(jsonPath("$.contact.phone").value("0900000000"))
                .andExpect(jsonPath("$.contact.email").value(data.get("email")))
                .andExpect(jsonPath("$.contact.note").value(data.get("note")));
        call(get(list)).andExpect(status().isOk()).andExpect(jsonPath("$[0].contact").doesNotExist());
        call(get(detail + "/payment")).andExpect(status().isOk()).andExpect(jsonPath("$.contact").doesNotExist());
        mvc.perform(get(detail).header("Authorization", "Bearer " + token("END_CUSTOMER", null))).andExpect(status().isNotFound());
        int other = store("private-" + UUID.randomUUID(), "ACTIVE");
        for (String role : java.util.List.of("STORE_ADMIN", "MERCHANDISER")) {
            String staff = "Bearer " + token(role, storeId);
            mvc.perform(get("/api/store/orders/" + order).header("Authorization", staff))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.orderId").value(order));
            mvc.perform(get("/api/store/orders").header("Authorization", staff))
                    .andExpect(status().isOk()).andExpect(jsonPath("$[0].contact").doesNotExist());
            mvc.perform(get("/api/store/orders/" + order).header("Authorization", "Bearer " + token(role, other)))
                    .andExpect(status().isNotFound());
        }
        assertFalse(logs.getAll().contains(data.get("email")));
        assertFalse(logs.getAll().contains(data.get("note")));
        assertFalse(logs.getAll().contains("0900000000"));
        assertFalse(logs.getAll().contains("+84 900.000-000"));
        jdbc.update("UPDATE customer_order SET contact_full_name=NULL, contact_phone=NULL, contact_email=NULL, contact_note=NULL WHERE order_id=?", order);
        call(get(detail)).andExpect(status().isOk()).andExpect(jsonPath("$.contact").doesNotExist());
    }

    /** DEC-20261230-02: the role on the server decides, and a Merchandiser read never touches the contact columns. */
    @Test
    void onlyTheStoreAdminOfTheStoreReadsThePickupContact() throws Exception {
        int id = product(storeId, false);
        batch(id, 5, "ACTIVE", null);
        add(id, 1, 0).andExpect(status().isOk());
        var data = java.util.Map.of("fullName", "Private Recipient", "phone", "0987654321",
                "email", "private-contact@example.test", "note", "Private pickup note");
        String created = call(pickup(quoteCart(), data)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String detail = "/api/store/orders/" + json.readTree(created).path("orderId").asLong();
        String admin = "Bearer " + token("STORE_ADMIN", storeId);
        var merchandiserUser = users.createPendingUser("Cart test", UUID.randomUUID() + "@example.test", "MERCHANDISER", storeId, null, null);
        jdbc.update("UPDATE app_user SET status='ACTIVE',email_verified_at=CURRENT_TIMESTAMP WHERE user_id=?", merchandiserUser.id());
        String merchandiser = "Bearer " + auth.token(users.findById(merchandiserUser.id())).accessToken();

        var adminResponse = mvc.perform(get(detail).header("Authorization", admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contact.fullName").value(data.get("fullName")))
                .andExpect(jsonPath("$.contact.phone").value(data.get("phone")))
                .andExpect(jsonPath("$.contact.email").value(data.get("email")))
                .andExpect(jsonPath("$.contact.note").value(data.get("note")))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn().getResponse().getContentAsString();

        var sql = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(JdbcTemplate.class);
        var level = logger.getLevel();
        logger.setLevel(ch.qos.logback.classic.Level.DEBUG);
        sql.start();
        logger.addAppender(sql);
        String merchandiserResponse;
        try {
            merchandiserResponse = mvc.perform(get(detail).param("role", "STORE_ADMIN").header("X-Role", "STORE_ADMIN")
                            .header("Authorization", merchandiser)).andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                    .andReturn().getResponse().getContentAsString();
        } finally {
            logger.detachAppender(sql);
            logger.setLevel(level);
        }
        assertTrue(sql.list.stream().anyMatch(event -> event.getFormattedMessage().contains("customer_order")), "order SQL is captured");
        assertTrue(sql.list.stream().noneMatch(event -> event.getFormattedMessage().contains("contact_")), "contact columns are not read");
        for (String value : data.values()) assertFalse(merchandiserResponse.contains(value), "no contact text in the response");
        var expected = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(adminResponse);
        expected.putNull("contact");
        assertEquals(expected, json.readTree(merchandiserResponse), "same order and same shape, with contact null");

        int other = store("other-contact-" + UUID.randomUUID(), "ACTIVE");
        for (String role : List.of("STORE_ADMIN", "MERCHANDISER")) {
            String foreign = mvc.perform(get(detail).header("Authorization", "Bearer " + token(role, other)))
                    .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
            for (String value : data.values()) assertFalse(foreign.contains(value));
        }
        mvc.perform(get(detail).header("Authorization", "Bearer " + token("SYSTEM_ADMIN", null))).andExpect(status().isForbidden());
        mvc.perform(get(detail).header("Authorization", "Bearer " + customer)).andExpect(status().isForbidden());

        // The same account and token after a role change: the stored role decides, not the token.
        jdbc.update("UPDATE app_user SET role_id=(SELECT role_id FROM role WHERE code='STORE_ADMIN') WHERE user_id=?", merchandiserUser.id());
        mvc.perform(get(detail).header("Authorization", merchandiser)).andExpect(status().isOk())
                .andExpect(jsonPath("$.contact.email").value(data.get("email")));
        jdbc.update("UPDATE app_user SET role_id=(SELECT role_id FROM role WHERE code='MERCHANDISER') WHERE user_id=?", merchandiserUser.id());

        jdbc.update("UPDATE customer_order SET contact_full_name=NULL, contact_phone=NULL, contact_email=NULL, contact_note=NULL WHERE store_id=?", storeId);
        for (String staff : List.of(admin, merchandiser)) {
            String old = mvc.perform(get(detail).header("Authorization", staff)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertTrue(json.readTree(old).has("contact") && json.readTree(old).get("contact").isNull(), "an old order keeps contact null");
        }
    }

    private String checkoutPath() {
        return base.substring(0, base.length() - "/cart".length()) + "/checkout";
    }

    private long quoteCart() throws Exception {
        var result = call(post(checkoutPath() + "/quotes")).andExpect(status().isCreated());
        return json.readTree(result.andReturn().getResponse().getContentAsString()).get("quoteId").asLong();
    }

    private MockHttpServletRequestBuilder confirm(long quote, String key, String method) throws Exception {
        return post(checkoutPath() + "/orders").header("Idempotency-Key", key).contentType("application/json")
                .content(json.writeValueAsString(java.util.Map.of("quoteId", quote, "contact", OrderFixture.CONTACT, "paymentMethod", method)));
    }

    private void assertConsumedCart() throws Exception {
        call(get(base)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.items").isEmpty());
        assertEquals(0, count("shopping_cart_item"));
        assertEquals(0, count("shopping_cart_bundle_group"));
        assertEquals(0, count("shopping_cart_bundle_component"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM storefront_event WHERE store_id=? AND event_type='CART_CLEARED'",
                Integer.class, storeId));
    }

    @Test
    void checkoutConsumesDiscountedComboOnlyInItsStoreAndReplayLeavesNewItems() throws Exception {
        String slug = "other-" + UUID.randomUUID();
        int other = product(store(slug,"ACTIVE"), false);
        batch(other, 5, "ACTIVE", null);
        call(post(url(slug) + "/items").header("If-Match", tag(0)).contentType("application/json")
                .content(item(other, 1))).andExpect(status().isOk());
        int first = product(storeId, false), second = product(storeId, false);
        jdbc.update("UPDATE product SET selling_price=20 WHERE product_id=?", second);
        batch(first, 10, "ACTIVE", null);
        batch(second, 10, "ACTIVE", null);
        bundlePromotion(activeBlock(List.of(first, second)), "30.00", "24.00");
        bundle(bundleKey(), 0).andExpect(status().isOk()).andExpect(jsonPath("$.cart.subtotal").value(24));
        assertEquals(1, count("shopping_cart_bundle_group"));
        assertEquals(2, count("shopping_cart_bundle_component"));
        long quote = quoteCart();
        var result = call(confirm(quote, "pickup", "PAY_AT_PICKUP")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(24)).andExpect(jsonPath("$.savings").value(6));
        long order = json.readTree(result.andReturn().getResponse().getContentAsString()).get("orderId").asLong();
        assertConsumedCart();
        call(get(url(slug))).andExpect(jsonPath("$.version").value(1)).andExpect(jsonPath("$.items[0].productId").value(other));
        add(first, 2, 2).andExpect(status().isOk());
        call(confirm(quote, "pickup", "PAY_AT_PICKUP")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderId").value(order));
        call(post(checkoutPath() + "/orders/" + order + "/cancel").header("Idempotency-Key", "cancel"))
                .andExpect(status().is2xxSuccessful());
        call(get(base)).andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.items[0].productId").value(first)).andExpect(jsonPath("$.items[0].quantity").value(2));
    }

    @Autowired vn.edu.fpt.paspm.storefront.checkout.CheckoutService checkout;

    @Test
    void checkoutTransferConsumesCartOnlyAfterSuccessfulCreation() throws Exception {
        int product = product(storeId, false);
        batch(product, 10, "ACTIVE", null);
        jdbc.update("UPDATE product SET selling_price=10.25 WHERE product_id=?", product);
        add(product, 1, 0).andExpect(status().isOk());
        var field = org.springframework.test.util.ReflectionTestUtils.getField(checkout, "sepay");
        var simulated = org.springframework.beans.BeanUtils.instantiateClass(field.getClass());
        org.springframework.test.util.ReflectionTestUtils.setField(simulated, "enabled", true);
        org.springframework.test.util.ReflectionTestUtils.setField(simulated, "mode", "TEST");
        org.springframework.test.util.ReflectionTestUtils.setField(simulated, "prefix", "PS");
        org.springframework.test.util.ReflectionTestUtils.setField(simulated, "secret", UUID.randomUUID().toString());
        org.springframework.test.util.ReflectionTestUtils.setField(simulated, "accounts", storeId + ":TESTBANK:670123456:TEST");
        mvc.perform(put("/api/store/payments/sepay/account").header("Authorization", "Bearer " + token("STORE_ADMIN", storeId))
                .contentType("application/json")
                .content("{\"bankCode\":\"TESTBANK\",\"accountNumber\":\"670123456\",\"accountName\":\"PASPM TEST\"}"))
                .andExpect(status().isOk());
        org.springframework.test.util.ReflectionTestUtils.setField(checkout, "sepay", simulated);
        try {
            call(confirm(quoteCart(), "fraction", "SEPAY_TRANSFER")).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_TRANSFER_AMOUNT"));
            assertEquals(0, count("customer_order"));
            assertEquals(0, count("inventory_reservation"));
            call(get(base)).andExpect(jsonPath("$.version").value(1)).andExpect(jsonPath("$.items[0].productId").value(product));
            jdbc.update("UPDATE product SET selling_price=10 WHERE product_id=?", product);
            call(confirm(quoteCart(), "transfer", "SEPAY_TRANSFER")).andExpect(status().isCreated())
                    .andExpect(jsonPath("$.paymentMethod").value("SEPAY_TRANSFER")).andExpect(jsonPath("$.totalAmount").value(10));
            assertConsumedCart();
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(checkout, "sepay", field);
        }
    }

    @Test
    void checkoutConcurrentConfirmationsConsumeCartOnce() throws Exception {
        int product = product(storeId, false);
        batch(product, 5, "ACTIVE", null);
        add(product, 1, 0).andExpect(status().isOk());
        long quote = quoteCart();
        var start = new java.util.concurrent.CyclicBarrier(2);
        Callable<Long> request = () -> {
            start.await(10, TimeUnit.SECONDS);
            var response = call(confirm(quote, "same", "PAY_AT_PICKUP")).andExpect(status().isCreated());
            return json.readTree(response.andReturn().getResponse().getContentAsString()).get("orderId").asLong();
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(request);
            var b = pool.submit(request);
            assertEquals(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, count("customer_order"));
        assertEquals(1, count("inventory_reservation"));
        assertConsumedCart();
    }

    private String bundleKey() throws Exception {
        return json.readTree(mvc.perform(get(base.substring(0, base.length() - "/cart".length()) + "/home")).andExpect(status().isOk())
                .andExpect(jsonPath("$.zones[0].placements[0].bundleKey").isString())
                .andReturn().getResponse().getContentAsString())
                .path("zones").get(0).path("placements").get(0).path("bundleKey").asText();
    }

    private org.springframework.test.web.servlet.ResultActions bundle(String key, long version) throws Exception {
        return call(bundleRequest(base, key, version));
    }

    private MockHttpServletRequestBuilder bundleRequest(String cartUrl, String key, long version) throws Exception {
        return post(cartUrl + "/bundles").header("If-Match", tag(version)).contentType("application/json")
                .content(json.writeValueAsString(java.util.Map.of("bundleKey", key)));
    }

    private record Block(long campaign, long layout, int snapshot, int actor) {}

    private long bundlePromotion(Block block, String referencePrice, String finalPrice) {
        return insertPromotion(block, "BUNDLE", null, "FIXED_PRICE", referencePrice,
                referencePrice, finalPrice, null);
    }

    private long productPromotion(Block block, int productId, String referencePrice, String finalPrice,
            Instant startsAt, Instant endsAt) {
        return insertPromotion(block, "PRODUCT", productId, "FIXED_AMOUNT", "2.00",
                referencePrice, finalPrice, new Instant[] {startsAt, endsAt});
    }

    private long insertPromotion(Block block, String type, Integer productId, String discountType,
            String discountValue, String referencePrice, String finalPrice, Instant[] period) {
        Instant startsAt = period == null ? Instant.now().minusSeconds(60) : period[0];
        Instant endsAt = period == null ? Instant.now().plusSeconds(3600) : period[1];
        jdbc.update("""
                INSERT INTO campaign_promotion(store_id,campaign_id,promotion_type,product_id,layout_id,block_no,
                    discount_type,discount_value,reference_price,reference_cost,final_price,starts_at,ends_at,
                    activated_at,created_by,updated_by)
                VALUES (?,?,?,?,?,1,?,?,?,0,?,?,?,CURRENT_TIMESTAMP,?,?)
                """, storeId, block.campaign(), type, productId, block.layout(), discountType,
                new BigDecimal(discountValue), new BigDecimal(referencePrice), new BigDecimal(finalPrice),
                java.sql.Timestamp.from(startsAt), java.sql.Timestamp.from(endsAt), block.actor(), block.actor());
        return jdbc.queryForObject("SELECT promotion_id FROM campaign_promotion WHERE store_id=? AND campaign_id=?",
                Long.class, storeId, block.campaign());
    }

    private Block activeBlock(List<Integer> products) {
        var placements = products.stream()
                .map(id -> java.util.Map.of("zone", "BUNDLE", "blockNo", 1, "productId", id)).toList();
        int actor = users.createPendingUser("Test merchandiser", UUID.randomUUID() + "@example.test",
                "MERCHANDISER", storeId, null, null).id();
        LocalDate asOf = timeZone.today().minusDays(1);
        jdbc.update("""
                INSERT INTO utility_snapshot(store_id,created_by,range_start,range_end,as_of_date,
                    config_snapshot,source_hash,matrix_hash,total_weighted_utility,rounding_scale,status)
                VALUES (?,?,?,?,?,'{}',?,?,0,6,'READY')
                """, storeId, actor, asOf.minusDays(1), asOf, asOf, "a".repeat(64), "b".repeat(64));
        int snapshot = jdbc.queryForObject("SELECT snapshot_id FROM utility_snapshot WHERE store_id=?", Integer.class, storeId);
        jdbc.update("INSERT INTO campaign(store_id,utility_snapshot_id,name,created_by) VALUES (?,?,?,?)",
                storeId, snapshot, "Bundle campaign", actor);
        long campaign = jdbc.queryForObject("SELECT campaign_id FROM campaign WHERE store_id=?", Long.class, storeId);
        jdbc.update("""
                INSERT INTO storefront_layout(store_id,campaign_id,utility_snapshot_id,role,status,version,name,created_by)
                VALUES (?,?,?,'B','READY',1,'Selected',?)
                """, storeId, campaign, snapshot, actor);
        long layout = jdbc.queryForObject("SELECT layout_id FROM storefront_layout WHERE store_id=?", Long.class, storeId);
        jdbc.update("""
                INSERT INTO storefront_layout_revision(store_id,layout_id,version,placements_json,content_sha256,created_by)
                VALUES (?,?,1,?,?,?)
                """, storeId, layout, json.valueToTree(placements).toString(), "c".repeat(64), actor);
        jdbc.update("""
                UPDATE campaign SET layout_b_id=?,selected_layout_id=?,decision='CHOOSE_B',status='ACTIVE'
                WHERE campaign_id=?
                """, layout, layout, campaign);
        for (int i = 0; i < products.size(); i++) {
            jdbc.update("""
                    INSERT INTO layout_placement(store_id,layout_id,utility_snapshot_id,product_id,zone,block_no,position)
                    VALUES (?,?,?,?,'BUNDLE',1,?)
                    """, storeId, layout, snapshot, products.get(i), i + 1);
        }
        return new Block(campaign, layout, snapshot, actor);
    }

    private void recommendation(Block block, List<Integer> products, int minimum) {
        String identity = UUID.randomUUID().toString().replace("-", "") + "a".repeat(32);
        String key = products.stream().sorted().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        String policy = """
                {"version":1,"maxBundleSize":4,"minSupportCount":2,"minSupportRatio":0.05,
                 "minConfidence":0.5,"minimumSellableQuantity":%d,"ruleVersion":"F06_RULES_V1_1"}
                """.formatted(minimum);
        jdbc.update("""
                INSERT INTO recommendation(store_id,utility_snapshot_id,identity_hash,canonical_key,type,utility,
                    rule_version,policy_version,policy_snapshot,evidence,generation_eligibility,explanation,
                    review_status,version,created_by,reviewed_by,reviewed_at,review_reason)
                VALUES (?,?,?,?,'BUNDLE',10,'F06_RULES_V1_1',1,?,'{}','{}','[]','APPROVED',1,?,?,CURRENT_TIMESTAMP,'Approved for test')
                """, storeId, block.snapshot(), identity, key, policy, block.actor(), block.actor());
        long recommendation = jdbc.queryForObject("SELECT recommendation_id FROM recommendation WHERE store_id=? AND identity_hash=?",
                Long.class, storeId, identity);
        for (int product : products) {
            jdbc.update("INSERT INTO recommendation_item(recommendation_id,store_id,product_id) VALUES (?,?,?)",
                    recommendation, storeId, product);
        }
    }

    private void assertBundleEvent(Block block, String type, String origin, int units, String failure) {
        var rows = jdbc.query("""
                SELECT event_type,campaign_id,layout_id,layout_version,block_no,bundle_origin,added_product_units,failure_code
                FROM storefront_event WHERE store_id=? AND event_type LIKE 'BUNDLE_%'
                """, (rs, row) -> {
            assertEquals(type, rs.getString("event_type"));
            assertEquals(block.campaign(), rs.getLong("campaign_id"));
            assertEquals(block.layout(), rs.getLong("layout_id"));
            assertEquals(1L, rs.getLong("layout_version"));
            assertEquals(1, rs.getInt("block_no"));
            assertEquals(origin, rs.getString("bundle_origin"));
            assertEquals(units, rs.getInt("added_product_units"));
            assertEquals(failure, rs.getString("failure_code"));
            return type;
        }, storeId);
        assertEquals(List.of(type), rows);
    }

    private org.springframework.test.web.servlet.ResultActions call(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + customer));
    }

    private org.springframework.test.web.servlet.ResultActions add(int product, int quantity, long version) throws Exception {
        return call(post(base + "/items").header("If-Match", tag(version)).contentType("application/json")
                .content(item(product, quantity)));
    }

    private org.springframework.test.web.servlet.ResultActions quantity(long item, int quantity, long version) throws Exception {
        return call(patch(base + "/items/" + item).header("If-Match", tag(version)).contentType("application/json")
                .content(json.writeValueAsString(java.util.Map.of("quantity", quantity))));
    }

    private static String item(int product, int quantity) {
        return "{\"productId\":" + product + ",\"quantity\":" + quantity + "}";
    }

    private static String tag(long version) { return "\"" + version + "\""; }
    private static String url(String slug) { return "/api/storefront/" + slug + "/cart"; }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE store_id=?", Integer.class, storeId);
    }

    private long line() {
        return jdbc.queryForObject("SELECT item_id FROM shopping_cart_item WHERE store_id=?", Long.class, storeId);
    }

    private long cartId() {
        return jdbc.queryForObject("SELECT cart_id FROM shopping_cart WHERE store_id=?", Long.class, storeId);
    }

    private String token(String role, Integer store) {
        var user = users.createPendingUser("Cart test", UUID.randomUUID() + "@example.test", role, store, null, null);
        jdbc.update("UPDATE app_user SET status='ACTIVE',email_verified_at=CURRENT_TIMESTAMP WHERE user_id=?", user.id());
        return auth.token(users.findById(user.id())).accessToken();
    }

    private int store(String slug, String status) {
        jdbc.update("INSERT INTO store(name,slug,status) VALUES (?,?,?)", slug, slug, status);
        return jdbc.queryForObject("SELECT store_id FROM store WHERE slug=?", Integer.class, slug);
    }

    private int product(int store, boolean requiresExpiry) {
        var sku = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status)
                VALUES (?,?,?,'each',?,10,2,'ACTIVE')
                """, store, sku, sku, requiresExpiry);
        return jdbc.queryForObject("SELECT product_id FROM product WHERE store_id=? AND sku=?", Integer.class, store, sku);
    }

    private void batch(int product, int quantity, String status, LocalDate date) {
        jdbc.update("""
                INSERT INTO inventory_batch(product_id,batch_code,received_at,expiry_date,initial_quantity,remaining_quantity,status)
                VALUES (?,?,CURRENT_TIMESTAMP,?,?,?,?)
                """, product, UUID.randomUUID().toString(), date, quantity, quantity, status);
    }
}
