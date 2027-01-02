package vn.edu.fpt.paspm.storefront.checkout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import vn.edu.fpt.paspm.auth.AuthService;
import vn.edu.fpt.paspm.user.UserRepository;

/** DEC-20261219-01: Store Admin-only order status changes and the enforced order state machine. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:orderstatus;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.flyway.enabled=true",
        "paspm.jwt-secret=order-status-test-signing-key-at-least-thirty-two-bytes",
        "paspm.otp-secret=order-status-test-otp-key-with-at-least-thirty-two-bytes",
        "paspm.bootstrap-email=", "paspm.bootstrap-password="
})
@AutoConfigureMockMvc
class OrderStatusTransitionIntegrationTest {
    private static final List<String> STATUSES = List.of(
            "PENDING_PAYMENT", "CONFIRMED", "PREPARING", "READY", "COMPLETED", "CANCELLED", "EXPIRED");
    private static final Map<String, Set<String>> UNPAID_ALLOWED = Map.of(
            "PENDING_PAYMENT", Set.of("PREPARING", "CANCELLED"),
            "PREPARING", Set.of("READY", "CANCELLED"),
            "READY", Set.of("COMPLETED", "CANCELLED"));
    private static final Map<String, Set<String>> PAID_ALLOWED = Map.of(
            "CONFIRMED", Set.of("PREPARING"),
            "PREPARING", Set.of("READY"),
            "READY", Set.of("COMPLETED"));

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuthService auth;
    @Autowired UserRepository users;
    @Autowired ObjectMapper json;

    int storeId;
    private String slug;
    String admin;
    private int product;

    @BeforeEach
    void setUp() {
        slug = "order-status-" + UUID.randomUUID();
        jdbc.update("INSERT INTO store(name,slug,status) VALUES (?,?,'ACTIVE')", slug, slug);
        storeId = jdbc.queryForObject("SELECT store_id FROM store WHERE slug=?", Integer.class, slug);
        admin = token("STORE_ADMIN", storeId);
        product = product();
        batch(product, 10);
    }

    @Autowired PendingOrderExpiry expiry;

    @ParameterizedTest
    @ValueSource(strings = {"PAY_AT_PICKUP", "SEPAY_TRANSFER"})
    void expiryRacingDetailSendsOneNotice(String paymentMethod) throws Exception {
        String customer = token("END_CUSTOMER", null);
        long id = unpaidOrder(customer, product, 1);
        if ("SEPAY_TRANSFER".equals(paymentMethod)) {
            jdbc.update("UPDATE customer_order SET payment_method=?,sepay_mode='TEST' WHERE order_id=?", paymentMethod,id);
        }
        expireHoldDeadline(id);
        var job = java.util.concurrent.CompletableFuture.runAsync(expiry::sweep);
        mvc.perform(get(checkoutUrl() + "/orders/" + id).header("Authorization", "Bearer " + customer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fulfillmentStatus").value("EXPIRED"));
        job.get(10, java.util.concurrent.TimeUnit.SECONDS);
        expiry.sweep();
        assertEquals(List.of("Order #" + id + " has expired. The items are no longer held."),
            jdbc.queryForList("""
                    SELECT message FROM notification_inbox WHERE entity_id=? AND event_type='ORDER_EXPIRED'
                      AND title='Order expired' AND recipient_role='END_CUSTOMER'
                    """, String.class, id));
        assertEquals(1L, version(id));
    }

    @Test void repeatedExpiryLeavesPreparingAndReleasesPendingOnce() throws Exception {
        long preparing = unpaidOrder(1);
        change(preparing, 0, "PREPARING", "start").andExpect(status().isOk());
        long pending = unpaidOrder(1);
        expireHoldDeadline(preparing);
        expireHoldDeadline(pending);
        expiry.sweep();
        expiry.sweep();
        assertEquals("HELD", reservationStatus(preparing));
        assertEquals("EXPIRED", reservationStatus(pending));
        assertEquals(1L, version(pending));
        assertEquals(10, remaining(product));
    }

    /** The history key of the expiry is already taken, so closing this order fails every time. */
    private void blockExpiry(long orderId) {
        jdbc.update("""
                INSERT INTO customer_order_status_history(store_id,order_id,actor_type,from_status,to_status,idempotency_key)
                VALUES (?,?,'SYSTEM','PENDING_PAYMENT','EXPIRED',?)
                """, storeId, orderId, "expiry-" + orderId);
    }

    private void unblockExpiry(long orderId) {
        jdbc.update("DELETE FROM customer_order_status_history WHERE order_id=? AND idempotency_key=?",
                orderId, "expiry-" + orderId);
    }

    void overdueSince(long orderId, int seconds) {
        expireHoldDeadline(orderId);
        jdbc.update("UPDATE customer_order SET expires_at=? WHERE order_id=?",
                Timestamp.from(Instant.now().minusSeconds(seconds)), orderId);
    }

    String storedStatus(long orderId) {
        return jdbc.queryForObject("SELECT fulfillment_status FROM customer_order WHERE order_id=?", String.class, orderId);
    }

    int expiryRecords(long orderId) {
        return jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM customer_order_status_history WHERE order_id=? AND to_status='EXPIRED') * 100
                     + (SELECT COUNT(*) FROM notification_inbox WHERE entity_id=? AND event_type='ORDER_EXPIRED')
                """, Integer.class, orderId, orderId);
    }

    /** Copies of one order, without items or a hold. */
    List<Long> copies(long source, int count) {
        var ids = new java.util.ArrayList<Long>();
        for (int n = 0; n < count; n++) {
            jdbc.update("""
                    INSERT INTO checkout_quote(store_id,customer_user_id,cart_id,cart_version,currency,status,quoted_at,expires_at,
                        subtotal,savings,total_amount)
                    SELECT q.store_id,q.customer_user_id,q.cart_id,q.cart_version,q.currency,q.status,q.quoted_at,q.expires_at,
                        q.subtotal,q.savings,q.total_amount
                    FROM checkout_quote q JOIN customer_order o ON o.quote_id=q.quote_id WHERE o.order_id=?
                    """, source);
            String key = UUID.randomUUID().toString();
            jdbc.update("""
                    INSERT INTO customer_order(store_id,customer_user_id,quote_id,idempotency_key,subtotal,savings,total_amount,
                        expires_at,payment_method)
                    SELECT store_id,customer_user_id,(SELECT MAX(quote_id) FROM checkout_quote),?,subtotal,savings,total_amount,
                        expires_at,payment_method
                    FROM customer_order WHERE order_id=?
                    """, key, source);
            ids.add(jdbc.queryForObject("SELECT order_id FROM customer_order WHERE idempotency_key=?", Long.class, key));
        }
        return ids;
    }

    @Test
    void anOrderThatAlwaysFailsDoesNotStopLaterOrders() throws Exception {
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(PendingOrderExpiry.class);
        var logged = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        logged.start();
        var level = logger.getLevel();
        logger.setLevel(ch.qos.logback.classic.Level.WARN);
        logger.addAppender(logged);
        long failing = unpaidOrder(1), second = unpaidOrder(1), third = unpaidOrder(1);
        overdueSince(failing, 7200);
        overdueSince(second, 7100);
        overdueSince(third, 7000);
        blockExpiry(failing);
        try {
            expiry.sweep();
            assertEquals(List.of("PENDING_PAYMENT", "EXPIRED", "EXPIRED"),
                    Stream.of(failing, second, third).map(this::storedStatus).toList());
            assertEquals("HELD", reservationStatus(failing));
            assertEquals(List.of(101, 101), Stream.of(second, third).map(this::expiryRecords).toList());
            assertEquals(List.of("Could not close overdue order " + failing + " of Store " + storeId + "."), logged.list.stream()
                    .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                    .filter(text -> text.contains(" " + failing + " ")).distinct().toList());
            logged.list.forEach(event -> org.junit.jupiter.api.Assertions.assertNull(event.getThrowableProxy()));
        } finally {
            logger.detachAppender(logged);
            logger.setLevel(level);
            unblockExpiry(failing);
        }
        expiry.sweep();
        expiry.sweep();
        assertEquals(List.of(101, 101, 101), Stream.of(failing, second, third).map(this::expiryRecords).toList());
        assertEquals("EXPIRED", reservationStatus(failing));
        assertEquals(1L, version(failing));
    }

    @Test
    void moreFailingOrdersThanOnePageDoNotHideNewerOnes() throws Exception {
        long newer = unpaidOrder(1);
        overdueSince(newer, 9000);
        var failing = copies(newer, 105);
        // Equal deadlines on both sides of a page end are told apart by order ID.
        for (long id : failing) blockExpiry(id);
        overdueSince(newer, 7000);
        try {
            expiry.sweep();
            assertEquals("EXPIRED", storedStatus(newer));
            assertEquals(101, expiryRecords(newer));
            assertEquals(Set.of("PENDING_PAYMENT"), failing.stream().map(this::storedStatus)
                    .collect(java.util.stream.Collectors.toSet()));
        } finally {
            failing.forEach(id -> forceState(id, "CANCELLED", "UNPAID"));
        }
    }

    @Test
    void aSweepThatReachesItsLimitContinuesInTheNextOne() throws Exception {
        long newer = unpaidOrder(1);
        overdueSince(newer, 9000);
        var failing = copies(newer, 7);
        for (long id : failing) blockExpiry(id);
        overdueSince(newer, 7000);
        try {
            expiry.sweep(2, 4);
            expiry.sweep(2, 4);
            assertEquals("EXPIRED", storedStatus(newer));
            assertEquals(101, expiryRecords(newer));
        } finally {
            failing.forEach(id -> forceState(id, "CANCELLED", "UNPAID"));
            expiry.sweep(); // The second sweep also stopped at its limit, so this one goes back to the oldest order.
        }
    }

    @Test
    void everyOrderFilterKeepsTheEffectiveStatusOrderAndPaging() throws Exception {
        String customer = token("END_CUSTOMER", null);
        long source = unpaidOrder(customer, product, 1);
        var ids = new java.util.ArrayList<>(copies(source, 16));
        ids.add(source);
        var shown = new java.util.HashMap<Long, String>();
        var now = Instant.now();
        for (int n = 0; n < ids.size(); n++) {
            // Two orders of each status, and three overdue ones that no sweep has closed yet; creation times repeat.
            String status = n < 14 ? STATUSES.get(n % 7) : "PENDING_PAYMENT";
            jdbc.update("UPDATE customer_order SET fulfillment_status=?,created_at=?,expires_at=? WHERE order_id=?", status,
                    Timestamp.from(now.minusSeconds(n % 5)), Timestamp.from(now.plusSeconds(n < 14 ? 3600 : -5)), ids.get(n));
            shown.put(ids.get(n), n < 14 ? status : "EXPIRED");
        }
        var created = new java.util.HashMap<Long, Integer>();
        for (int n = 0; n < ids.size(); n++) created.put(ids.get(n), n % 5);
        var newest = ids.stream().sorted(java.util.Comparator.<Long>comparingInt(created::get)
                .thenComparing(java.util.Comparator.reverseOrder())).toList();
        var groups = new java.util.LinkedHashMap<String, Set<String>>();
        groups.put("?filter=ALL", Set.copyOf(STATUSES));
        groups.put("?filter=IN_PROGRESS", Set.of("PENDING_PAYMENT", "CONFIRMED", "PREPARING", "READY"));
        groups.put("?filter=COMPLETED", Set.of("COMPLETED"));
        groups.put("?filter=CANCELLED", Set.of("CANCELLED", "EXPIRED"));
        for (String status : STATUSES) groups.put("?status=" + status, Set.of(status));
        try {
            for (var group : groups.entrySet()) {
                boolean own = group.getKey().startsWith("?filter");
                String url = (own ? checkoutUrl() + "/orders" : "/api/store/orders") + group.getKey();
                var expected = newest.stream().filter(id -> group.getValue().contains(shown.get(id))).toList();
                for (int size : List.of(2, 100)) {
                    var read = new java.util.ArrayList<Long>();
                    for (int page = 0; page <= expected.size() / size; page++) {
                        var rows = json.readTree(mvc.perform(get(url + "&pageSize=" + size + "&page=" + page)
                                        .header("Authorization", "Bearer " + (own ? customer : admin)))
                                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
                        for (var row : rows) {
                            read.add(row.path("orderId").asLong());
                            assertEquals(shown.get(row.path("orderId").asLong()), row.path("fulfillmentStatus").asText());
                        }
                    }
                    assertEquals(expected, read, url + " by " + size);
                }
            }
        } finally {
            ids.forEach(id -> forceState(id, "CANCELLED", "UNPAID"));
        }
    }

    @Test void pickupHoldPreviewHistoryAndExpiredFilter() throws Exception {
        String customer = token("END_CUSTOMER", null);
        long id = unpaidOrder(customer, product, 3);
        String url = checkoutUrl() + "/orders";
        mvc.perform(get(url + "?filter=IN_PROGRESS").header("Authorization","Bearer " + customer))
                .andExpect(jsonPath("$[0].itemCount").value(3)).andExpect(jsonPath("$[0].productCount").value(1))
                .andExpect(jsonPath("$[0].firstProductName").isNotEmpty());
        expireHoldDeadline(id);
        mvc.perform(get(url + "?filter=IN_PROGRESS").header("Authorization","Bearer " + customer))
                .andExpect(jsonPath("$").isEmpty());
        mvc.perform(get(url + "?filter=CANCELLED").header("Authorization","Bearer " + customer))
                .andExpect(jsonPath("$[0].fulfillmentStatus").value("EXPIRED"));
        mvc.perform(get("/api/store/orders?status=PENDING_PAYMENT").header("Authorization","Bearer " + admin))
                .andExpect(jsonPath("$").isEmpty());
        mvc.perform(get(url + "/" + id).header("Authorization","Bearer " + customer))
                .andExpect(jsonPath("$.history[0].actor").value("CUSTOMER"))
                .andExpect(jsonPath("$.history[1].actor").value("SYSTEM"))
                .andExpect(jsonPath("$.history[1].status").value("EXPIRED"));
        assertEquals("EXPIRED", reservationStatus(id));
    }

    @ParameterizedTest
    @ValueSource(strings={"CUSTOMER_REQUEST","NOT_COLLECTED","OUT_OF_STOCK","OTHER"})
    void storeCancellationRequiresAndBindsReason(String reason) throws Exception {
        long id = unpaidOrder(1);
        String body = "{\"expectedVersion\":0,\"status\":\"CANCELLED\"";
        for (String invalid : List.of("", ",\"reason\":\"OTHER\"", ",\"reason\":\"BAD\"", ",\"reason\":\"OTHER\",\"note\":\"" + "x".repeat(201) + "\"")) {
            mvc.perform(statusRequest(id,admin,0,"CANCELLED","cancel").content(body + invalid + "}"))
                    .andExpect(status().isBadRequest());
        }
        var request = body + ",\"reason\":\"" + reason + "\",\"note\":\"Demo\"}";
        for (int n=0;n<2;n++) mvc.perform(statusRequest(id,admin,0,"CANCELLED","cancel").content(request))
                .andExpect(status().isOk());
        mvc.perform(statusRequest(id,admin,0,"CANCELLED","cancel").content(request.replace("Demo","Changed")))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/store/orders/" + id).header("Authorization","Bearer " + admin))
                .andExpect(jsonPath("$.history[1].actor").value("STORE"))
                .andExpect(jsonPath("$.history[1].reason").value(reason))
                .andExpect(jsonPath("$.history[1].note").value("Demo"))
                .andExpect(jsonPath("$.history[1].actorId").doesNotExist());
    }

    @Test
    void aBlankCancellationNoteIsTheSameAsNoNote() throws Exception {
        String body = "{\"expectedVersion\":0,\"status\":\"CANCELLED\",\"reason\":\"%s\"%s}";
        var same = List.of("", ",\"note\":null", ",\"note\":\"\"", ",\"note\":\"  \\t \"");
        for (String first : same) {
            long id = unpaidOrder(1);
            for (String note : java.util.stream.Stream.concat(Stream.of(first), same.stream()).toList()) {
                mvc.perform(statusRequest(id, admin, 0, "CANCELLED", "blank").content(body.formatted("OUT_OF_STOCK", note)))
                        .andExpect(status().isOk());
            }
            assertEquals(List.of("none"), jdbc.queryForList("""
                    SELECT COALESCE(cancellation_note,'none') FROM customer_order_status_history WHERE order_id=?
                    """, String.class, id));
            mvc.perform(statusRequest(id, admin, 0, "CANCELLED", "blank").content(body.formatted("OUT_OF_STOCK", ",\"note\":\"Demo\"")))
                    .andExpect(status().isConflict());
        }
        long other = unpaidOrder(1);
        mvc.perform(statusRequest(other, admin, 0, "CANCELLED", "blank").content(body.formatted("OTHER", ",\"note\":\"   \"")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void merchandiserCannotChangeStatusButCanStillReadOrders() throws Exception {
        long orderId = unpaidOrder(2);
        String merchandiser = token("MERCHANDISER", storeId);

        for (String target : List.of("PREPARING", "CANCELLED", "COMPLETED")) {
            mvc.perform(statusRequest(orderId, merchandiser, 0, target, "merch-" + target))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/store/orders").header("Authorization", "Bearer " + merchandiser))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].orderId").value(orderId));
        mvc.perform(get("/api/store/orders/" + orderId).header("Authorization", "Bearer " + merchandiser))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fulfillmentStatus").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.version").value(0));
        assertEquals(0, history(orderId));
    }

    @Test
    void unpaidOrderFollowsPreparingReadyAndCollectsPaymentAtCompletion() throws Exception {
        long orderId = unpaidOrder(3);

        change(orderId, 0, "PREPARING", "prep").andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillmentStatus").value("PREPARING"))
                .andExpect(jsonPath("$.paymentStatus").value("UNPAID"))
                .andExpect(jsonPath("$.version").value(1));
        change(orderId, 1, "READY", "ready").andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillmentStatus").value("READY"))
                .andExpect(jsonPath("$.paymentStatus").value("UNPAID"));
        assertEquals(10, remaining(product));
        assertEquals(0, salesTransactions(orderId));

        change(orderId, 2, "COMPLETED", "complete").andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillmentStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.paymentStatus").value("PAID"))
                .andExpect(jsonPath("$.paidAmount").value(30));

        assertEquals(7, remaining(product));
        assertEquals("CONSUMED", reservationStatus(orderId));
        assertEquals(1, salesTransactions(orderId));
        assertEquals(3, jdbc.queryForObject("""
                SELECT SUM(i.quantity) FROM transaction_item i JOIN sales_transaction t
                  ON t.store_id=i.store_id AND t.transaction_id=i.transaction_id
                WHERE t.store_id=? AND t.source_order_id=?
                """, Integer.class, storeId, Long.toString(orderId)));
        assertEquals(List.of("PENDING_PAYMENT>PREPARING", "PREPARING>READY", "READY>COMPLETED"), transitions(orderId));
    }

    @Test
    void completionConsumesExactlyTheHeldBatchAllocation() throws Exception {
        int multiBatch = product();
        int first = batch(multiBatch, 2, java.time.LocalDate.now().plusDays(30));
        int second = batch(multiBatch, 5, java.time.LocalDate.now().plusDays(3));
        long orderId = unpaidOrder(multiBatch, 4);
        int heldFirst = held(orderId, first);
        int heldSecond = held(orderId, second);
        assertEquals(4, heldFirst + heldSecond);
        advanceUnpaidToReady(orderId);

        change(orderId, 2, "COMPLETED", "held-complete").andExpect(status().isOk());

        assertEquals(2 - heldFirst, batchRemaining(first));
        assertEquals(5 - heldSecond, batchRemaining(second));
    }

    @Test
    void preparingUnpaidOrderKeepsItsHoldUntilCompletionEvenAfterTheOriginalDeadline() throws Exception {
        long orderId = unpaidOrder(8);
        change(orderId, 0, "PREPARING", "prep").andExpect(status().isOk());
        expireHoldDeadline(orderId);

        // The held 8 units stay protected: another customer can buy only the remaining 2.
        String other = token("END_CUSTOMER", null);
        addToCart(other, product, 3, 0).andExpect(status().isOk());
        long quote = quote(other);
        mvc.perform(post(checkoutUrl() + "/orders").header("Authorization", "Bearer " + other)
                        .header("Idempotency-Key", "other-order").contentType("application/json")
                        .content(OrderFixture.body(quote)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INSUFFICIENT_SELLABLE_STOCK"));
        mvc.perform(patch("/api/inventory-batches/" + batchId(product)).header("Authorization", "Bearer " + admin)
                        .contentType("application/json").content("{\"remainingQuantity\":7}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVENTORY_BATCH_RESERVED"));

        change(orderId, 1, "READY", "ready").andExpect(status().isOk());
        change(orderId, 2, "COMPLETED", "complete").andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentStatus").value("PAID"));
        assertEquals(2, remaining(product));
        assertEquals(1, salesTransactions(orderId));
    }

    @Test
    void pendingOrderWhoseHoldExpiredCannotStartPreparing() throws Exception {
        long orderId = unpaidOrder(1);
        expireHoldDeadline(orderId);

        change(orderId, 0, "PREPARING", "late-prep").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_STATUS_CONFLICT"));
        assertEquals(0, history(orderId));
        assertEquals("EXPIRED", jdbc.queryForObject("SELECT fulfillment_status FROM customer_order WHERE order_id=?",
                String.class, orderId));
        assertEquals("EXPIRED", reservationStatus(orderId));
    }

    @Test
    void onlinePaidOrderKeepsConfirmedPreparingReadyCompletedPath() throws Exception {
        long orderId = paidOrder(4);
        assertEquals(6, remaining(product));

        change(orderId, 1, "PREPARING", "paid-prep").andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillmentStatus").value("PREPARING"));
        change(orderId, 2, "READY", "paid-ready").andExpect(status().isOk());
        change(orderId, 3, "COMPLETED", "paid-complete").andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillmentStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.paymentStatus").value("PAID"));

        assertEquals(6, remaining(product));
        assertEquals(1, salesTransactions(orderId));
    }

    @ParameterizedTest(name = "unpaid {0} -> {1}")
    @MethodSource("invalidUnpaidTransitions")
    void invalidUnpaidTransitionsReturnConflictAndChangeNothing(String from, String target) throws Exception {
        long orderId = unpaidOrder(1);
        forceState(orderId, from, "UNPAID");
        assertRejected(orderId, target);
    }

    @ParameterizedTest(name = "paid {0} -> {1}")
    @MethodSource("invalidPaidTransitions")
    void invalidPaidTransitionsReturnConflictAndChangeNothing(String from, String target) throws Exception {
        long orderId = paidOrder(1);
        forceState(orderId, from, "PAID");
        assertRejected(orderId, target);
    }

    @ParameterizedTest(name = "terminal {0} -> {1}")
    @MethodSource("terminalTransitions")
    void terminalStatesAcceptNoTransition(String from, String payment, String target) throws Exception {
        long orderId = unpaidOrder(1);
        forceState(orderId, from, payment);
        assertRejected(orderId, target);
    }

    @Test
    void unknownStatusValueIsAConflict() throws Exception {
        long orderId = unpaidOrder(1);
        assertRejected(orderId, "SHIPPED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING_PAYMENT", "PREPARING", "READY"})
    void storeAdminCancelsUnpaidOrderAndReleasesItsHold(String from) throws Exception {
        long orderId = unpaidOrder(4);
        long version = 0;
        if (!from.equals("PENDING_PAYMENT")) {
            change(orderId, 0, "PREPARING", "c-prep").andExpect(status().isOk());
            version = 1;
        }
        if (from.equals("READY")) {
            change(orderId, 1, "READY", "c-ready").andExpect(status().isOk());
            version = 2;
        }
        if (!from.equals("PENDING_PAYMENT")) expireHoldDeadline(orderId);

        change(orderId, version, "CANCELLED", "cancel").andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillmentStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.paymentStatus").value("UNPAID"));

        assertEquals("RELEASED", reservationStatus(orderId));
        assertEquals(10, remaining(product));
        assertEquals(0, salesTransactions(orderId));
        mvc.perform(patch("/api/inventory-batches/" + batchId(product)).header("Authorization", "Bearer " + admin)
                        .contentType("application/json").content("{\"remainingQuantity\":1}"))
                .andExpect(status().isOk());
    }

    @Test
    void customerCancellationRulesAreUnchanged() throws Exception {
        String customer = token("END_CUSTOMER", null);
        long pending = unpaidOrder(customer, product, 1);
        mvc.perform(post(checkoutUrl() + "/orders/" + pending + "/cancel")
                        .header("Authorization", "Bearer " + customer).header("Idempotency-Key", "customer-cancel"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fulfillmentStatus").value("CANCELLED"));
        assertEquals("RELEASED", reservationStatus(pending));

        long preparing = unpaidOrder(customer, product, 1);
        change(preparing, 0, "PREPARING", "cust-prep").andExpect(status().isOk());
        mvc.perform(post(checkoutUrl() + "/orders/" + preparing + "/cancel")
                        .header("Authorization", "Bearer " + customer).header("Idempotency-Key", "customer-cancel-2"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ORDER_NOT_CANCELLABLE"));
    }

    @Test
    void idempotentReplayReturnsTheSameResultWithoutRepeatingSideEffects() throws Exception {
        long orderId = unpaidOrder(2);
        advanceUnpaidToReady(orderId);

        for (int replay = 0; replay < 3; replay++) {
            change(orderId, 2, "COMPLETED", "complete-once").andExpect(status().isOk())
                    .andExpect(jsonPath("$.fulfillmentStatus").value("COMPLETED"))
                    .andExpect(jsonPath("$.version").value(3));
        }
        change(orderId, 0, "PREPARING", "adv-prep").andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillmentStatus").value("COMPLETED"));
        change(orderId, 2, "CANCELLED", "complete-once").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_CONFLICT"));

        assertEquals(8, remaining(product));
        assertEquals(1, salesTransactions(orderId));
        assertEquals(3, history(orderId));
        for (String type : List.of("ORDER_CREATED","STORE_ORDER_CREATED","ORDER_PREPARING","ORDER_READY",
                "ORDER_PAYMENT_SUCCEEDED","STORE_ORDER_PAID","ORDER_COMPLETED")) {
            assertEquals(1,jdbc.queryForObject("""
                    SELECT COUNT(*) FROM notification_inbox WHERE store_id=? AND entity_id=? AND event_type=?
                    """,Integer.class,storeId,orderId,type),type);
        }
    }

    @Test
    void staleVersionIsRejected() throws Exception {
        long orderId = unpaidOrder(1);
        change(orderId, 0, "PREPARING", "prep").andExpect(status().isOk());

        change(orderId, 0, "READY", "stale").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_VERSION_CONFLICT"));
    }

    @Test
    void concurrentCompletionsWithTheSameVersionCommitExactlyOnce() throws Exception {
        long orderId = unpaidOrder(2);
        advanceUnpaidToReady(orderId);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                String key = "race-" + i;
                calls.add(() -> {
                    start.await();
                    return change(orderId, 2, "COMPLETED", key).andReturn().getResponse().getStatus();
                });
            }
            var futures = calls.stream().map(pool::submit).toList();
            start.countDown();
            List<Integer> codes = new ArrayList<>();
            for (var future : futures) codes.add(future.get(30, TimeUnit.SECONDS));
            assertEquals(1, codes.stream().filter(code -> code == 200).count(), codes.toString());
            assertEquals(3, codes.stream().filter(code -> code == 409).count(), codes.toString());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(8, remaining(product));
        assertEquals(1, salesTransactions(orderId));
        assertEquals(3, history(orderId));
        for (String type : List.of("ORDER_CREATED","STORE_ORDER_CREATED","ORDER_PREPARING","ORDER_READY",
                "ORDER_PAYMENT_SUCCEEDED","STORE_ORDER_PAID","ORDER_COMPLETED")) {
            assertEquals(1,jdbc.queryForObject("""
                    SELECT COUNT(*) FROM notification_inbox WHERE store_id=? AND entity_id=? AND event_type=?
                    """,Integer.class,storeId,orderId,type),type);
        }
    }

    static Stream<Arguments> invalidUnpaidTransitions() {
        return invalid(UNPAID_ALLOWED);
    }

    static Stream<Arguments> invalidPaidTransitions() {
        return invalid(PAID_ALLOWED);
    }

    static Stream<Arguments> terminalTransitions() {
        return Stream.of(new String[] {"COMPLETED", "PAID"}, new String[] {"CANCELLED", "UNPAID"},
                        new String[] {"EXPIRED", "UNPAID"})
                .flatMap(state -> STATUSES.stream().map(target -> Arguments.of(state[0], state[1], target)));
    }

    private static Stream<Arguments> invalid(Map<String, Set<String>> allowed) {
        return allowed.entrySet().stream().flatMap(entry -> STATUSES.stream()
                .filter(target -> !entry.getValue().contains(target))
                .map(target -> Arguments.of(entry.getKey(), target)));
    }

    private void assertRejected(long orderId, String target) throws Exception {
        long version = version(orderId);
        String before = jdbc.queryForObject("SELECT fulfillment_status FROM customer_order WHERE order_id=?",
                String.class, orderId);
        int historyBefore = history(orderId);
        change(orderId, version, target, "invalid-" + target).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_STATUS_CONFLICT"));
        assertEquals(version, version(orderId));
        assertEquals(before, jdbc.queryForObject("SELECT fulfillment_status FROM customer_order WHERE order_id=?",
                String.class, orderId));
        assertEquals(historyBefore, history(orderId));
        assertEquals(0, salesTransactions(orderId));
    }

    private void advanceUnpaidToReady(long orderId) throws Exception {
        change(orderId, 0, "PREPARING", "adv-prep").andExpect(status().isOk());
        change(orderId, 1, "READY", "adv-ready").andExpect(status().isOk());
    }

    private ResultActions change(long orderId, long version, String target, String key) throws Exception {
        return mvc.perform(statusRequest(orderId, admin, version, target, key));
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder statusRequest(long orderId,
            String token, long version, String target, String key) throws Exception {
        return patch("/api/store/orders/" + orderId + "/status").header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", key).contentType("application/json")
                .content(json.writeValueAsString("CANCELLED".equals(target) ? Map.of("expectedVersion",version,"status",target,"reason","CUSTOMER_REQUEST") : Map.of("expectedVersion", version, "status", target)));
    }

    long unpaidOrder(int quantity) throws Exception {
        return unpaidOrder(product, quantity);
    }

    private long unpaidOrder(int productId, int quantity) throws Exception {
        return unpaidOrder(token("END_CUSTOMER", null), productId, quantity);
    }

    private long unpaidOrder(String customer, int productId, int quantity) throws Exception {
        long cartVersion = json.readTree(mvc.perform(get(cartUrl()).header("Authorization", "Bearer " + customer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("version").asLong();
        addToCart(customer, productId, quantity, cartVersion).andExpect(status().isOk());
        long quote = quote(customer);
        String body = mvc.perform(post(checkoutUrl() + "/orders").header("Authorization", "Bearer " + customer)
                        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json")
                        .content(OrderFixture.body(quote)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var result = json.readTree(body);
        org.junit.jupiter.api.Assertions.assertTrue(result.path("originalSubtotal").isNumber());
        assertEquals(0, result.path("originalSubtotal").decimalValue().compareTo(
                result.path("subtotal").decimalValue().add(result.path("savings").decimalValue())));
        return result.path("orderId").asLong();
    }

    /** Simulates the historical exact-transfer settlement (CONFIRMED, PAID, hold consumed). */
    private long paidOrder(int quantity) throws Exception {
        long orderId = unpaidOrder(quantity);
        jdbc.update("""
                UPDATE inventory_batch SET remaining_quantity=remaining_quantity-? WHERE batch_id=?
                """, quantity, batchId(product));
        jdbc.update("UPDATE inventory_reservation SET status='CONSUMED',version=version+1 WHERE order_id=?", orderId);
        jdbc.update("""
                UPDATE customer_order SET fulfillment_status='CONFIRMED',payment_status='PAID',paid_amount=total_amount,
                  version=version+1 WHERE order_id=?
                """, orderId);
        jdbc.update("""
                INSERT INTO customer_order_status_history(store_id,order_id,actor_type,from_status,to_status,idempotency_key)
                VALUES (?,?,'SYSTEM','PENDING_PAYMENT','CONFIRMED',?)
                """, storeId, orderId, "payment-" + orderId);
        return orderId;
    }

    private void forceState(long orderId, String fulfillment, String payment) {
        jdbc.update("""
                UPDATE customer_order SET fulfillment_status=?,payment_status=?,
                  paid_amount=CASE WHEN ?='PAID' THEN total_amount ELSE 0 END WHERE order_id=?
                """, fulfillment, payment, payment, orderId);
    }

    private void expireHoldDeadline(long orderId) {
        var past = Timestamp.from(Instant.now().minusSeconds(60));
        jdbc.update("UPDATE customer_order SET expires_at=? WHERE order_id=?", past, orderId);
        jdbc.update("UPDATE inventory_reservation SET expires_at=? WHERE order_id=?", past, orderId);
    }

    private ResultActions addToCart(String customer, int productId, int quantity, long version) throws Exception {
        return mvc.perform(post(cartUrl() + "/items").header("Authorization", "Bearer " + customer)
                .header("If-Match", "\"" + version + "\"").contentType("application/json")
                .content("{\"productId\":" + productId + ",\"quantity\":" + quantity + "}"));
    }

    private long quote(String customer) throws Exception {
        String body = mvc.perform(post(checkoutUrl() + "/quotes").header("Authorization", "Bearer " + customer))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var result = json.readTree(body);
        org.junit.jupiter.api.Assertions.assertTrue(result.path("originalSubtotal").isNumber());
        assertEquals(0, result.path("originalSubtotal").decimalValue().compareTo(
                result.path("subtotal").decimalValue().add(result.path("savings").decimalValue())));
        return result.path("quoteId").asLong();
    }

    private String cartUrl() { return "/api/storefront/" + slug + "/cart"; }
    private String checkoutUrl() { return "/api/storefront/" + slug + "/checkout"; }

    private long version(long orderId) {
        return jdbc.queryForObject("SELECT version FROM customer_order WHERE order_id=?", Long.class, orderId);
    }

    private int history(long orderId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_order_status_history WHERE order_id=? AND actor_type='USER'
                """, Integer.class, orderId);
    }

    private List<String> transitions(long orderId) {
        return jdbc.query("""
                SELECT from_status,to_status FROM customer_order_status_history
                WHERE order_id=? AND actor_type='USER' ORDER BY history_id
                """, (rs, row) -> rs.getString(1) + ">" + rs.getString(2), orderId);
    }

    private int salesTransactions(long orderId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM sales_transaction WHERE store_id=? AND source_order_id=?",
                Integer.class, storeId, Long.toString(orderId));
    }

    String reservationStatus(long orderId) {
        return jdbc.queryForObject("SELECT status FROM inventory_reservation WHERE order_id=?", String.class, orderId);
    }

    private int remaining(int productId) {
        return jdbc.queryForObject("SELECT SUM(remaining_quantity) FROM inventory_batch WHERE product_id=?",
                Integer.class, productId);
    }

    private int held(long orderId, int batchId) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(rb.quantity),0) FROM inventory_reservation_batch rb
                JOIN inventory_reservation r ON r.store_id=rb.store_id AND r.reservation_id=rb.reservation_id
                WHERE r.order_id=? AND rb.batch_id=?
                """, Integer.class, orderId, batchId);
    }

    private int batchRemaining(int batchId) {
        return jdbc.queryForObject("SELECT remaining_quantity FROM inventory_batch WHERE batch_id=?",
                Integer.class, batchId);
    }

    private int batchId(int productId) {
        return jdbc.queryForObject("SELECT MIN(batch_id) FROM inventory_batch WHERE product_id=?",
                Integer.class, productId);
    }

    @Test
    void listPaginationBoundsAreCheckedBeforeQuerying() throws Exception {
        String system = token("SYSTEM_ADMIN", null);
        String customer = token("END_CUSTOMER", null);
        for (var route : Map.of("/api/system/payments/reconciliation", system,
                "/api/store/payments/reconciliation", admin, "/api/store/orders", admin,
                checkoutUrl() + "/orders", customer).entrySet()) {
            for (String query : List.of("pageSize=1", "pageSize=100", "page=0"))
                mvc.perform(get(route.getKey()+"?"+query).header("Authorization","Bearer "+route.getValue()))
                        .andExpect(status().isOk());
            for (String query : List.of("pageSize=0","pageSize=-1","pageSize=101","pageSize=500",
                    "page=-1","page=2147483647&pageSize=100"))
                mvc.perform(get(route.getKey()+"?"+query).header("Authorization","Bearer "+route.getValue()))
                        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
        }
        mvc.perform(get("/api/system/payments/reconciliation?pageSize=0").header("Authorization","Bearer "+admin))
                .andExpect(status().isForbidden());
    }

    private String token(String role, Integer store) {
        var user = users.createPendingUser("Order status test", UUID.randomUUID() + "@example.test", role, store,
                null, null);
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

    private int batch(int productId, int quantity) {
        return batch(productId, quantity, null);
    }

    private int batch(int productId, int quantity, java.time.LocalDate expiry) {
        String code = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO inventory_batch(product_id,batch_code,received_at,expiry_date,initial_quantity,
                  remaining_quantity,status) VALUES (?,?,CURRENT_TIMESTAMP,?,?,?,'ACTIVE')
                """, productId, code, expiry, quantity, quantity);
        return jdbc.queryForObject("SELECT batch_id FROM inventory_batch WHERE batch_code=?", Integer.class, code);
    }
}
