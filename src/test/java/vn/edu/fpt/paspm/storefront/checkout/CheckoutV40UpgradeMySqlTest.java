package vn.edu.fpt.paspm.storefront.checkout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.edu.fpt.paspm.deployment.MySqlTestDatabase;
import vn.edu.fpt.paspm.storefront.cart.CartService;
import vn.edu.fpt.paspm.user.UserRepository;
import vn.edu.fpt.paspm.utility.UtilityTimeZone;

@SpringBootTest(properties = {
        "spring.flyway.enabled=true", "spring.flyway.target=38",
        "paspm.jwt-secret=01234567890123456789012345678901",
        "paspm.otp-secret=test-only-otp-key-with-at-least-thirty-two-bytes",
        "paspm.bootstrap-email=", "paspm.bootstrap-password="
})
@EnabledIfSystemProperty(named = "paspm.test.mysql", matches = "true")
class CheckoutV40UpgradeMySqlTest {
    private static final String STORE = "checkout-upgrade";
    private static final BigDecimal AMOUNT = new BigDecimal("30.00");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        MySqlTestDatabase.create().register(registry);
    }

    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    @Autowired CartService carts;
    @Autowired CheckoutService checkout;
    @Autowired UserRepository users;
    @Autowired UtilityTimeZone timeZone;

    @Test
    void populatedCheckoutRecordsSurviveV40AndLaterOrdersStillCompleteUsingFefo() {
        assertEquals("38", currentVersion());
        // This historical fixture deliberately stays on V38–V40, before the V43 inbox exists.
        org.springframework.test.util.ReflectionTestUtils.setField(checkout, "inbox",
                org.mockito.Mockito.mock(vn.edu.fpt.paspm.notification.Inbox.class));
        // The current storefront also reads the Store industry, a V44 column that V38–V40 do not have.
        jdbc.execute("ALTER TABLE store ADD COLUMN industry VARCHAR(30) NOT NULL DEFAULT 'FOOD_BEVERAGE'");
        // The current order writer also needs the nullable contact columns in this pre-V41 fixture.
        new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.ClassPathResource("db/migration/V48__pickup_contact.sql")).execute(dataSource);
        var fixture = seedStore();

        long historicalOrderId = settleAndComplete(fixture, "before-upgrade");
        var historicalRows = historicalCheckoutRows();
        historicalRows.forEach((table, rows) -> assertFalse(rows.isEmpty(), table));
        var oldChecksums = migrationChecksums();

        var flyway = Flyway.configure().dataSource(dataSource).target("40").load();
        assertEquals(2, flyway.migrate().migrationsExecuted);
        flyway.validate();
        assertEquals("40", currentVersion());
        assertEquals(oldChecksums, migrationChecksums());
        assertEquals(historicalRows, historicalCheckoutRows());

        var historicalOrder = checkout.getCustomerOrder(STORE, fixture.customerId(), historicalOrderId);
        assertEquals("COMPLETED", historicalOrder.fulfillmentStatus());
        assertEquals("PAID", historicalOrder.paymentStatus());
        assertEquals(AMOUNT, historicalOrder.totalAmount());
        assertEquals(List.of(historicalOrderId), checkout.customerOrders(STORE, fixture.customerId(), 0, 20)
                .stream().map(CheckoutContracts.OrderSummary::orderId).toList());

        long newOrderId = settleAndComplete(fixture, "after-upgrade");
        assertEquals(List.of(newOrderId, historicalOrderId), checkout.customerOrders(STORE, fixture.customerId(), 0, 20)
                .stream().map(CheckoutContracts.OrderSummary::orderId).toList());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM sales_transaction WHERE store_id=?",
                Integer.class, fixture.storeId()));
    }

    private OrderFixture seedStore() {
        jdbc.update("INSERT INTO store(name,slug,status) VALUES ('Checkout upgrade',?,'ACTIVE')", STORE);
        int storeId = jdbc.queryForObject("SELECT store_id FROM store WHERE slug=?", Integer.class, STORE);
        int customerId = users.createPendingUser("Order customer", "order-customer@example.test",
                "END_CUSTOMER", null, null, null).id();
        int adminId = users.createPendingUser("Order admin", "order-admin@example.test",
                "STORE_ADMIN", storeId, null, null).id();
        jdbc.update("""
                UPDATE app_user SET status='ACTIVE',email_verified_at=CURRENT_TIMESTAMP
                WHERE user_id IN (?,?)
                """, customerId, adminId);
        checkout.putPaymentAccount(storeId, new CheckoutContracts.PaymentAccountRequest(
                "TESTBANK", "123456789", "Checkout upgrade"));
        return new OrderFixture(storeId, customerId, adminId);
    }

    private long settleAndComplete(OrderFixture fixture, String key) {
        int product = createProduct(fixture.storeId(), key);
        LocalDate today = timeZone.today();
        int late = createBatch(product, "late-" + key, 2, today.plusDays(5));
        int expired = createBatch(product, "expired-" + key, 7, today.minusDays(1));
        int early = createBatch(product, "early-" + key, 4, today.plusDays(1));
        var cart = carts.get(STORE, fixture.customerId());
        if (!cart.items().isEmpty()) {
            cart = carts.clear(STORE, fixture.customerId(), cart.version());
        }
        carts.add(STORE, fixture.customerId(), cart.version(), product, 3);
        var quote = checkout.createQuote(STORE, fixture.customerId());
        assertEquals(AMOUNT, quote.totalAmount());
        var order = checkout.createOrder(STORE, fixture.customerId(), "order-" + key, quote.quoteId(), null,
                new PickupContact("Fixture Buyer", "0900000000", "pickup@example.test", null));

        // DEC-20261219-02 FEFO: the batch expiring first covers the whole order; the expired batch is skipped.
        assertEquals(List.of(
                Map.of("batch_id", early, "quantity", 3)),
                jdbc.queryForList("""
                SELECT a.batch_id,a.quantity FROM inventory_reservation_batch a
                JOIN inventory_reservation r ON r.store_id=a.store_id AND r.reservation_id=a.reservation_id
                JOIN inventory_batch b ON b.batch_id=a.batch_id
                WHERE r.store_id=? AND r.order_id=? ORDER BY b.expiry_date
                """, fixture.storeId(), order.orderId()));
        assertEquals(4, remaining(early));
        assertEquals(2, remaining(late));
        assertEquals(7, remaining(expired));
        var attempt = checkout.createAttempt(STORE, fixture.customerId(), order.orderId(), "attempt-" + key);
        var transfer = new CheckoutService.VerifiedTransfer("transfer-" + key, "INCOMING", "TESTBANK",
                "123456789", attempt.transferReference(), AMOUNT, "a".repeat(64));
        assertEquals("PROCESSED", checkout.processVerifiedTransfer(transfer).status());
        var settled = checkout.getCustomerOrder(STORE, fixture.customerId(), order.orderId());
        assertEquals("PAID", settled.paymentStatus());
        assertEquals(1, remaining(early));
        assertEquals(2, remaining(late));
        assertEquals(7, remaining(expired));

        for (String status : List.of("PREPARING", "READY", "COMPLETED")) {
            settled = checkout.updateStatus(fixture.storeId(), order.orderId(), fixture.adminId(),
                    settled.version(), status, key + "-" + status);
            assertEquals(status, settled.fulfillmentStatus());
        }
        assertEquals("PAID", settled.paymentStatus());
        assertEquals(AMOUNT, settled.totalAmount());
        assertEquals(1, remaining(early));
        assertEquals(2, remaining(late));
        assertEquals(7, remaining(expired));
        return order.orderId();
    }

    private int createProduct(int storeId, String sku) {
        jdbc.update("""
                INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status)
                VALUES (?,?,?,'each',TRUE,10,2,'ACTIVE')
                """, storeId, sku, sku);
        return jdbc.queryForObject("SELECT product_id FROM product WHERE store_id=? AND sku=?",
                Integer.class, storeId, sku);
    }

    private int createBatch(int product, String code, int quantity, LocalDate expiry) {
        jdbc.update("""
                INSERT INTO inventory_batch(product_id,batch_code,received_at,expiry_date,initial_quantity,remaining_quantity,status)
                VALUES (?,?,CURRENT_TIMESTAMP,?,?,?,'ACTIVE')
                """, product, code, expiry, quantity, quantity);
        return jdbc.queryForObject("SELECT batch_id FROM inventory_batch WHERE product_id=? AND batch_code=?",
                Integer.class, product, code);
    }

    private int remaining(int batch) {
        return jdbc.queryForObject("SELECT remaining_quantity FROM inventory_batch WHERE batch_id=?",
                Integer.class, batch);
    }

    private Map<String, List<Map<String, Object>>> historicalCheckoutRows() {
        var rows = new LinkedHashMap<String, List<Map<String, Object>>>();
        rows.put("quotes", jdbc.queryForList("SELECT * FROM checkout_quote ORDER BY quote_id"));
        rows.put("quote items", jdbc.queryForList("SELECT * FROM checkout_quote_item ORDER BY quote_item_id"));
        rows.put("orders", jdbc.queryForList("SELECT * FROM customer_order ORDER BY order_id"));
        rows.put("order items", jdbc.queryForList("SELECT * FROM customer_order_item ORDER BY order_item_id"));
        rows.put("status history", jdbc.queryForList("SELECT * FROM customer_order_status_history ORDER BY history_id"));
        rows.put("inventory reservations", jdbc.queryForList("SELECT * FROM inventory_reservation ORDER BY reservation_id"));
        rows.put("batch allocations", jdbc.queryForList("SELECT * FROM inventory_reservation_batch ORDER BY allocation_id"));
        rows.put("payment attempts", jdbc.queryForList("SELECT * FROM payment_attempt ORDER BY payment_attempt_id"));
        rows.put("payment events", jdbc.queryForList("SELECT * FROM sepay_webhook_event ORDER BY webhook_event_id"));
        rows.put("sales", jdbc.queryForList("SELECT * FROM sales_transaction ORDER BY transaction_id"));
        return rows;
    }

    private String currentVersion() {
        return jdbc.queryForObject("""
                SELECT version FROM flyway_schema_history WHERE success=TRUE AND version IS NOT NULL
                ORDER BY installed_rank DESC LIMIT 1
                """, String.class);
    }

    private List<Map<String, Object>> migrationChecksums() {
        return jdbc.queryForList("""
                SELECT version,checksum FROM flyway_schema_history WHERE success=TRUE AND CAST(version AS UNSIGNED) <= 38
                ORDER BY installed_rank
                """);
    }

    private record OrderFixture(int storeId, int customerId, int adminId) {}
}
