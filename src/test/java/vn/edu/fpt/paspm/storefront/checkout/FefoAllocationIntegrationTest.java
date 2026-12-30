package vn.edu.fpt.paspm.storefront.checkout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import vn.edu.fpt.paspm.auth.AuthService;
import vn.edu.fpt.paspm.user.UserRepository;

/** DEC-20261219-02: batches are held and consumed FEFO (expiry, then received_at, then batch_id; no expiry last). */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:fefoallocation;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.flyway.enabled=true",
        "paspm.jwt-secret=fefo-allocation-test-signing-key-at-least-thirty-two-bytes",
        "paspm.otp-secret=fefo-allocation-test-otp-key-with-at-least-thirty-two-bytes",
        "SEPAY_ENABLED=true", "SEPAY_MODE=TEST", "SEPAY_PAYMENT_PREFIX=PS",
        "SEPAY_WEBHOOK_SECRET=local-test-fixture", "SEPAY_ACCOUNTS=",
        "paspm.bootstrap-email=", "paspm.bootstrap-password="
})
@AutoConfigureMockMvc
class FefoAllocationIntegrationTest {
    private static final ZoneId STORE_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuthService auth;
    @Autowired UserRepository users;
    @Autowired ObjectMapper json;
    @Autowired CheckoutService checkout;

    private int storeId;
    private String slug;
    private String admin;
    private int product;
    private LocalDate today;

    @BeforeEach
    void setUp() {
        slug = "fefo-" + UUID.randomUUID();
        jdbc.update("INSERT INTO store(name,slug,status) VALUES (?,?,'ACTIVE')", slug, slug);
        storeId = jdbc.queryForObject("SELECT store_id FROM store WHERE slug=?", Integer.class, slug);
        admin = token("STORE_ADMIN", storeId);
        product = product();
        today = LocalDate.now(STORE_ZONE);
    }

    @Test
    void earlierExpiryWinsOverOlderReceipt() throws Exception {
        int olderLaterExpiry = batch(5, today.plusDays(30), daysAgo(10));
        int newerEarlierExpiry = batch(5, today.plusDays(5), daysAgo(1));

        long orderId = order(token("END_CUSTOMER", null), 3);

        assertEquals(Map.of(newerEarlierExpiry, 3), held(orderId));
        complete(orderId);
        assertEquals(5, remaining(olderLaterExpiry));
        assertEquals(2, remaining(newerEarlierExpiry));
    }

    @Test
    void splitsAcrossBatchesByExpiryThenReceiptThenIdWithNoExpiryLast() throws Exception {
        int noExpiryOldest = batch(5, null, daysAgo(30));
        int laterReceivedSameExpiry = batch(2, today.plusDays(10), daysAgo(1));
        int earliestExpiry = batch(2, today.plusDays(3), daysAgo(2));
        int earlierReceivedSameExpiry = batch(2, today.plusDays(10), daysAgo(5));

        long orderId = order(token("END_CUSTOMER", null), 7);

        var expected = new LinkedHashMap<Integer, Integer>();
        expected.put(earliestExpiry, 2);
        expected.put(earlierReceivedSameExpiry, 2);
        expected.put(laterReceivedSameExpiry, 2);
        expected.put(noExpiryOldest, 1);
        assertEquals(expected, held(orderId));
        complete(orderId);
        assertEquals(0, remaining(earliestExpiry));
        assertEquals(0, remaining(earlierReceivedSameExpiry));
        assertEquals(0, remaining(laterReceivedSameExpiry));
        assertEquals(4, remaining(noExpiryOldest));
    }

    @Test
    void fullTiesFallBackToBatchId() throws Exception {
        Instant received = daysAgo(3);
        int first = batch(2, today.plusDays(7), received);
        int second = batch(2, today.plusDays(7), received);
        assertTrue(first < second);

        long orderId = order(token("END_CUSTOMER", null), 3);

        var expected = new LinkedHashMap<Integer, Integer>();
        expected.put(first, 2);
        expected.put(second, 1);
        assertEquals(expected, held(orderId));
    }

    @Test
    void expiredAndBlockedBatchesAreNeverAllocated() throws Exception {
        int expired = batch(5, today.minusDays(1), daysAgo(20));
        int blocked = batch(5, today.plusDays(1), daysAgo(15));
        jdbc.update("UPDATE inventory_batch SET status='BLOCKED' WHERE batch_id=?", blocked);
        int sellable = batch(5, today.plusDays(20), daysAgo(1));

        long orderId = order(token("END_CUSTOMER", null), 4);

        assertEquals(Map.of(sellable, 4), held(orderId));
        complete(orderId);
        assertEquals(5, remaining(expired));
        assertEquals(5, remaining(blocked));
        assertEquals(1, remaining(sellable));
    }

    @Test
    void holdOfANearExpiryBatchStillEndsAtItsExpiryDayBoundary() throws Exception {
        batch(5, today.plusDays(30), daysAgo(10));
        batch(5, today, daysAgo(1));

        long orderId = order(token("END_CUSTOMER", null), 2);

        Instant boundary = today.plusDays(1).atStartOfDay(STORE_ZONE).toInstant();
        Instant fifteenMinutes = Instant.now().plus(15, ChronoUnit.MINUTES);
        Instant expected = boundary.isBefore(fifteenMinutes) ? boundary : fifteenMinutes;
        Instant actual = jdbc.queryForObject("SELECT expires_at FROM customer_order WHERE order_id=?",
                Timestamp.class, orderId).toInstant();
        assertTrue(!actual.isAfter(expected.plusSeconds(5)) && !actual.isAfter(boundary),
                "hold " + actual + " must not pass " + expected);
    }

    @Test
    void onlinePaidSettlementConsumesTheFefoHold() throws Exception {
        int olderLaterExpiry = batch(5, today.plusDays(30), daysAgo(10));
        int newerEarlierExpiry = batch(5, today.plusDays(5), daysAgo(1));
        String customerToken = token("END_CUSTOMER", null);
        long orderId = order(customerToken, 3);
        int customerId = jdbc.queryForObject("SELECT customer_user_id FROM customer_order WHERE order_id=?",
                Integer.class, orderId);
        mvc.perform(put("/api/store/payments/sepay/account").header("Authorization", "Bearer " + admin)
                        .contentType("application/json")
                        .content("{\"bankCode\":\"TESTBANK\",\"accountNumber\":\"" + UUID.randomUUID().toString()
                                .substring(0, 12) + "\",\"accountName\":\"PASPM TEST\"}"))
                .andExpect(status().isOk());
        var attempt = checkout.createAttempt(slug, customerId, orderId, "fefo-attempt");
        String account = jdbc.queryForObject("SELECT account_number FROM store_payment_account WHERE store_id=?",
                String.class, storeId);

        var result = checkout.processVerifiedTransfer(new CheckoutService.VerifiedTransfer(
                "fefo-transfer-" + orderId, "INCOMING", "TESTBANK", account, attempt.transferReference(),
                new BigDecimal("30.00"), "a".repeat(64)));

        assertEquals("PROCESSED", result.status());
        assertEquals(5, remaining(olderLaterExpiry));
        assertEquals(2, remaining(newerEarlierExpiry));
    }

    @Test
    void concurrentOrdersForTheLastUnitsHoldEachUnitOnce() throws Exception {
        int early = batch(2, today.plusDays(2), daysAgo(1));
        int late = batch(1, today.plusDays(9), daysAgo(9));
        List<String> customers = List.of(token("END_CUSTOMER", null), token("END_CUSTOMER", null),
                token("END_CUSTOMER", null));
        List<Long> quotes = new ArrayList<>();
        for (String customer : customers) quotes.add(quote(customer, 2));

        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(customers.size());
        List<Integer> codes = new ArrayList<>();
        try {
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < customers.size(); i++) {
                String customer = customers.get(i);
                long quote = quotes.get(i);
                calls.add(() -> {
                    start.await();
                    return mvc.perform(post(checkoutUrl() + "/orders").header("Authorization", "Bearer " + customer)
                                    .header("Idempotency-Key", UUID.randomUUID().toString())
                                    .contentType("application/json").content(OrderFixture.body(quote)))
                            .andReturn().getResponse().getStatus();
                });
            }
            var futures = calls.stream().map(pool::submit).toList();
            start.countDown();
            for (var future : futures) codes.add(future.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, codes.stream().filter(code -> code == 201).count(), codes.toString());
        assertEquals(2, codes.stream().filter(code -> code == 409).count(), codes.toString());
        Map<Integer, Integer> allHeld = jdbc.query("""
                SELECT rb.batch_id,SUM(rb.quantity) FROM inventory_reservation_batch rb
                JOIN inventory_reservation r ON r.store_id=rb.store_id AND r.reservation_id=rb.reservation_id
                WHERE r.store_id=? AND r.status='HELD' GROUP BY rb.batch_id
                """, rs -> {
                    Map<Integer, Integer> map = new LinkedHashMap<>();
                    while (rs.next()) map.put(rs.getInt(1), rs.getInt(2));
                    return map;
                }, storeId);
        assertEquals(Map.of(early, 2), allHeld);
        assertEquals(1, remaining(late));
    }

    @Autowired SePayConfig config;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"exact", "under", "over", "late", "cancelled", "wrongBank", "wrongCode", "out"})
    void signedSePayFlow(String scenario) throws Exception {
        String system = token("SYSTEM_ADMIN",null);
        int early = batch(5, today.plusDays(1), daysAgo(1));
        int late = batch(5, today.plusDays(9), daysAgo(4));
        String customer = token("END_CUSTOMER", null);
        String number = "999" + storeId;
        org.springframework.test.util.ReflectionTestUtils.setField(config, "accounts", storeId + ":MB:" + number + ":MBBank");
        checkout.putPaymentAccount(storeId, new CheckoutContracts.PaymentAccountRequest("MB", number, "QA"));
        String authHeader = "Bearer " + customer;
        mvc.perform(get(checkoutUrl()+"/payment-methods").header("Authorization", authHeader))
                .andExpect(status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$[1]").value("SEPAY_TRANSFER"));
        long quoteId = quote(customer, 3);
        var order = json.readTree(mvc.perform(post(checkoutUrl()+"/orders").header("Authorization", authHeader)
                .header("Idempotency-Key", "create").contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("quoteId", quoteId, "contact", OrderFixture.CONTACT, "paymentMethod", "SEPAY_TRANSFER"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        long id = order.required("orderId").asLong();
        String url = checkoutUrl()+"/orders/"+id;
        mvc.perform(patch("/api/store/orders/"+id+"/status").header("Authorization", "Bearer "+admin)
                .header("Idempotency-Key", "early").contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("expectedVersion", 0, "status", "PREPARING"))))
                .andExpect(status().isConflict());
        String code = null;
        for (String key : List.of("attempt", "retry")) {
            var payment = json.readTree(mvc.perform(post(url+"/payment-attempts").header("Authorization", authHeader)
                    .header("Idempotency-Key", key)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            if (code != null) assertEquals(code, payment.required("transferReference").asText());
            code = payment.required("transferReference").asText();
            assertTrue(code.matches("PS0[A-F0-9]{16}"));
            assertTrue(payment.required("qrUrl").asText().contains("&amount=30&des="+code));
        }
        if ("late".equals(scenario))
            jdbc.update("UPDATE customer_order SET expires_at=? WHERE order_id=?", Timestamp.from(daysAgo(1)), id);
        if ("cancelled".equals(scenario))
            mvc.perform(post(url+"/cancel").header("Authorization", authHeader).header("Idempotency-Key", "cancel"))
                    .andExpect(status().isOk());
        long providerId = id * 10;
        Map<String,Object> data = new LinkedHashMap<>(Map.of("id", providerId, "accountNumber", number,
                "gateway", "wrongBank".equals(scenario) ? "Other" : "MBBank",
                "code", "wrongCode".equals(scenario) ? "UNKNOWN" : code,
                "transferType", "out".equals(scenario) ? "out" : "in",
                "transferAmount", "under".equals(scenario) ? 29 : "over".equals(scenario) ? 31 : 30));
        webhook(data, 0, true, 401);
        webhook(data, 600, false, 401);
        assertEquals(0, eventCount(providerId));
        webhook(data, 0, false, 200);
        webhook(data, 0, false, 200);
        assertEquals(1, eventCount(providerId));
        boolean paid = "exact".equals(scenario);
        for (String type : java.util.List.of("ORDER_PAYMENT_SUCCEEDED","STORE_ORDER_PAID","PAYMENT_REQUIRED")) {
            assertEquals(paid || type.equals("PAYMENT_REQUIRED") ? 1 : 0, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM notification_inbox WHERE store_id=? AND entity_id=? AND event_type=?",
                    Integer.class,storeId,id,type),type);
        }
        if (!paid) {
            boolean assigned = !scenario.equals("wrongBank");
            var notice = json.readTree(mvc.perform(get("/api/notifications").header("Authorization","Bearer "+system))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("items").get(0);
            assertEquals("PAYMENT_RECONCILIATION_REQUIRED",notice.path("type").asText());
            assertEquals(assigned,notice.path("entityId").isNull());
            assertEquals(true,notice.path("storeId").isNull());
            assertEquals(assigned ? 1 : 0,jdbc.queryForObject("""
                    SELECT COUNT(*) FROM notification_inbox n JOIN sepay_webhook_event e ON e.webhook_event_id=n.entity_id
                    WHERE n.event_type='PAYMENT_RECONCILIATION_REQUIRED' AND n.recipient_role='STORE_ADMIN'
                    AND n.store_id=? AND e.provider_transaction_id=?
                    """,Integer.class,storeId,"TEST-"+providerId));
        }
        assertEquals(paid ? "PROCESSED" : "MANUAL_REVIEW", jdbc.queryForObject(
                "SELECT status FROM sepay_webhook_event WHERE provider_transaction_id=?", String.class, "TEST-"+providerId));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sales_transaction WHERE store_id=?", Integer.class, storeId));
        var result = checkout.getStoreOrder(storeId, id);
        assertEquals(paid, "PAID".equals(result.paymentStatus()));
        if (paid) {
            assertEquals("CONFIRMED", result.fulfillmentStatus());
            data.put("id", providerId+1);
            webhook(data, 0, false, 200);
            assertEquals("MANUAL_REVIEW", jdbc.queryForObject(
                    "SELECT status FROM sepay_webhook_event WHERE provider_transaction_id=?", String.class, "TEST-"+(providerId+1)));
            complete(id, 1);
        }
        assertEquals(paid ? 2 : 5, remaining(early));
        assertEquals(5, remaining(late));
    }

    private int eventCount(long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM sepay_webhook_event WHERE provider_transaction_id=?",
                Integer.class, "TEST-"+id);
    }

    private void webhook(Map<String,Object> data, int age, boolean invalid, int expected) throws Exception {
        byte[] bytes = json.writeValueAsBytes(data);
        String stamp = Long.toString(Instant.now().getEpochSecond()-age);
        var mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec("local-test-fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((stamp+".").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        String sig = invalid ? "0".repeat(64) : java.util.HexFormat.of().formatHex(mac.doFinal(bytes));
        var response = mvc.perform(post("/api/webhooks/sepay").contentType("application/json")
                .header("X-SePay-Timestamp",stamp).header("X-SePay-Signature","sha256="+sig).content(bytes))
                .andExpect(status().is(expected)).andReturn().getResponse();
        if (expected == 200) assertTrue(json.readTree(response.getContentAsString()).required("success").asBoolean());
    }

    private long order(String customer, int quantity) throws Exception {
        long quote = quote(customer, quantity);
        String body = mvc.perform(post(checkoutUrl() + "/orders").header("Authorization", "Bearer " + customer)
                        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json")
                        .content(OrderFixture.body(quote)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).path("orderId").asLong();
    }

    private long quote(String customer, int quantity) throws Exception {
        long cartVersion = json.readTree(mvc.perform(get(cartUrl()).header("Authorization", "Bearer " + customer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("version").asLong();
        mvc.perform(post(cartUrl() + "/items").header("Authorization", "Bearer " + customer)
                        .header("If-Match", "\"" + cartVersion + "\"").contentType("application/json")
                        .content("{\"productId\":" + product + ",\"quantity\":" + quantity + "}"))
                .andExpect(status().isOk());
        String body = mvc.perform(post(checkoutUrl() + "/quotes").header("Authorization", "Bearer " + customer))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).path("quoteId").asLong();
    }

    private void complete(long orderId) throws Exception {
        complete(orderId, 0);
    }

    private void complete(long orderId, int initialVersion) throws Exception {
        String[] steps = {"PREPARING", "READY", "COMPLETED"};
        for (int i = 0; i < steps.length; i++) {
            mvc.perform(patch("/api/store/orders/" + orderId + "/status").header("Authorization", "Bearer " + admin)
                            .header("Idempotency-Key", "fefo-" + steps[i]).contentType("application/json")
                            .content("{\"expectedVersion\":" + (initialVersion + i) + ",\"status\":\"" + steps[i] + "\"}"))
                    .andExpect(status().isOk());
        }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sales_transaction WHERE store_id=? AND source_order_id=?",
                Integer.class, storeId, Long.toString(orderId)));
    }

    /** Held quantity per batch in insertion (allocation) order. */
    private Map<Integer, Integer> held(long orderId) {
        return jdbc.query("""
                SELECT rb.batch_id,rb.quantity FROM inventory_reservation_batch rb
                JOIN inventory_reservation r ON r.store_id=rb.store_id AND r.reservation_id=rb.reservation_id
                WHERE r.order_id=? ORDER BY rb.allocation_id
                """, rs -> {
                    Map<Integer, Integer> map = new LinkedHashMap<>();
                    while (rs.next()) map.merge(rs.getInt(1), rs.getInt(2), Integer::sum);
                    return map;
                }, orderId);
    }

    private String cartUrl() { return "/api/storefront/" + slug + "/cart"; }
    private String checkoutUrl() { return "/api/storefront/" + slug + "/checkout"; }

    private static Instant daysAgo(int days) { return Instant.now().minus(days, ChronoUnit.DAYS); }

    private int remaining(int batchId) {
        return jdbc.queryForObject("SELECT remaining_quantity FROM inventory_batch WHERE batch_id=?", Integer.class,
                batchId);
    }

    private String token(String role, Integer store) {
        var user = users.createPendingUser("FEFO test", UUID.randomUUID() + "@example.test", role, store, null, null);
        jdbc.update("UPDATE app_user SET status='ACTIVE',email_verified_at=CURRENT_TIMESTAMP WHERE user_id=?",
                user.id());
        return auth.token(users.findById(user.id())).accessToken();
    }

    private int product() {
        var sku = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status)
                VALUES (?,?,?,'each',FALSE,10,2,'ACTIVE')
                """, storeId, sku, sku);
        return jdbc.queryForObject("SELECT product_id FROM product WHERE store_id=? AND sku=?", Integer.class,
                storeId, sku);
    }

    private int batch(int quantity, LocalDate expiry, Instant receivedAt) {
        String code = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO inventory_batch(product_id,batch_code,received_at,expiry_date,initial_quantity,
                  remaining_quantity,status) VALUES (?,?,?,?,?,?,'ACTIVE')
                """, product, code, Timestamp.from(receivedAt), expiry, quantity, quantity);
        return jdbc.queryForObject("SELECT batch_id FROM inventory_batch WHERE batch_code=?", Integer.class, code);
    }
}
