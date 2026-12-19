package vn.edu.fpt.paspm.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.edu.fpt.paspm.dashboard.CampaignRevenue.DailyRevenue;
import vn.edu.fpt.paspm.dashboard.CampaignRevenue.Revenue;
import vn.edu.fpt.paspm.dashboard.CampaignRevenue.Window;
import vn.edu.fpt.paspm.user.UserRepository;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:campaignrevenue;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.flyway.enabled=true",
        "paspm.jwt-secret=campaign-revenue-test-signing-key-at-least-thirty-two-bytes",
        "paspm.otp-secret=campaign-revenue-test-otp-key-at-least-thirty-two-bytes",
        "paspm.bootstrap-email=", "paspm.bootstrap-password="
})
class CampaignRevenueTest {
    private static final Instant START = Instant.parse("2026-12-01T16:00:00Z");
    private static final Instant MIDNIGHT = Instant.parse("2026-12-01T17:00:00Z");
    private static final Instant END = Instant.parse("2026-12-01T18:00:00Z");
    private static final Instant RESTART = Instant.parse("2026-12-02T04:00:00Z");
    private static final Instant AS_OF = Instant.parse("2026-12-02T07:00:00Z");
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired CampaignRevenue revenue;

    private Fixture store;

    @BeforeEach
    void setUp() {
        store = store();
    }

    @Test
    void recognizesImmutableF12TotalsInHalfOpenPeriodsOnStoreLocalDays() {
        var end = new Window(START, END);
        var active = new Window(RESTART, null);
        completed(store, START.minusSeconds(10), START, START.plusSeconds(1), "12345.25");
        long counted = completed(store, MIDNIGHT.minusSeconds(10), null, MIDNIGHT, "2345.50");
        completed(store, START, END.minusSeconds(1), END, "10.00");
        completed(store, START, END, END, "100000.00");
        completed(store, START, END.plusSeconds(20), END.plusSeconds(20), "200000.00");
        completed(store, START, RESTART, RESTART, "3030.25");
        completed(store, START, AS_OF.plusSeconds(1), AS_OF.plusSeconds(1), "300000.00");
        completed(store(), START, START, START, "400000.00");
        addF04Copy(counted, MIDNIGHT, "2345.50");

        Revenue result = summary(end, active, active);

        assertThat(result.complete()).isTrue();
        assertThat(result.storeRevenue()).isEqualByComparingTo("17731.00");
        assertThat(result.completedPaidOrders()).isEqualTo(4L);
        assertThat(result.dailyRevenue()).containsExactly(
                day("2026-12-01", "12345.25"), day("2026-12-02", "5385.75"));
    }

    @Test
    void excludesUnpaidCancelledAndIncompleteOrders() {
        order(store, "COMPLETED", "UNPAID", START, "100.00");
        order(store, "CANCELLED", "UNPAID", START, "100.00");
        long incomplete = order(store, "READY", "PAID", null, "100.00");
        recordPayment(store, incomplete, START);
        order(store, "EXPIRED", "REVIEW_REQUIRED", null, "100.00");

        Revenue result = summary(new Window(START, END));

        assertThat(result.complete()).isTrue();
        assertThat(result.storeRevenue()).isEqualByComparingTo("0.00");
        assertThat(result.completedPaidOrders()).isZero();
        assertThat(result.dailyRevenue()).isEmpty();
    }

    @Test
    void appliesPersistedPartialAndFullRefundsAfterCampaignEndToOriginalDays() {
        long partial = completed(store, START, START, START, "1000.50");
        refund(partial, "250.25", END.plusSeconds(10), "PARTIALLY_REFUNDED");
        refund(partial, "100.25", END.plusSeconds(20), "PARTIALLY_REFUNDED");
        long full = completed(store, START, MIDNIGHT, MIDNIGHT, "2000.00");
        refund(full, "2000.00", END.plusSeconds(10), "REFUNDED");

        Revenue result = summary(new Window(START, END));

        assertThat(result.complete()).isTrue();
        assertThat(result.storeRevenue()).isEqualByComparingTo("650.00");
        assertThat(result.completedPaidOrders()).isEqualTo(2L);
        assertThat(result.dailyRevenue()).containsExactly(day("2026-12-01", "650.00"), day("2026-12-02", "0.00"));
    }

    @Test
    void recognizesOnlyWhenBothConditionsHoldAndIncludesTheSnapshotInstant() {
        completed(store, AS_OF, MIDNIGHT, MIDNIGHT, "1000.00");

        Revenue result = summary(new Window(RESTART, null));

        assertThat(result.complete()).isTrue();
        assertThat(result.completedPaidOrders()).isEqualTo(1L);
        assertThat(result.dailyRevenue()).containsExactly(day("2026-12-02", "1000.00"));
    }

    @Test
    void ignoresRefundsAfterTheSnapshotInstant() {
        long order = completed(store, START, START, START, "1000.00");
        refund(order, "50.00", AS_OF, "PARTIALLY_REFUNDED");
        refund(order, "950.00", AS_OF.plusSeconds(1), "REFUNDED");

        Revenue result = summary(new Window(START, END));

        assertThat(result.complete()).isTrue();
        assertThat(result.completedPaidOrders()).isEqualTo(1L);
        assertThat(result.dailyRevenue()).containsExactly(day("2026-12-01", "950.00"));
    }

    @ParameterizedTest
    @CsvSource({
        "-1, 50.00, PARTIALLY_REFUNDED, 950.00",
        "-1, 1000.00, REFUNDED, 0.00",
        "0, 50.00, PARTIALLY_REFUNDED, 950.00",
        "0, 1000.00, REFUNDED, 0.00"
    })
    void appliesRefundAtOrBeforeCompletionToTheRecognitionDay(long secondsFromCompletion, String amount,
            String paymentStatus, String expectedNetRevenue) {
        long order = completed(store, START, MIDNIGHT, MIDNIGHT, "1000.00");
        refund(order, amount, MIDNIGHT.plusSeconds(secondsFromCompletion), paymentStatus);

        Revenue result = summary(new Window(START, END));

        assertThat(result.complete()).isTrue();
        assertThat(result.completedPaidOrders()).isEqualTo(1L);
        assertThat(result.storeRevenue()).isEqualByComparingTo(expectedNetRevenue);
        assertThat(result.dailyRevenue()).containsExactly(day("2026-12-02", expectedNetRevenue));
    }

    @Test
    void refundBeforeVerifiedPaymentLeavesRevenueUnavailable() {
        long order = completed(store, START, MIDNIGHT, MIDNIGHT, "1000.00");
        refund(order, "50.00", START.minusSeconds(1), "PARTIALLY_REFUNDED");

        assertUnavailable(summary(new Window(START, END)));
    }

    @Test
    void missingPaymentOrRefundEvidenceMakesTheWholeResultUnavailable() {
        long missingPayment = order(store, "COMPLETED", "PAID", MIDNIGHT, "2000.00");
        assertUnavailable(summary(new Window(START, END)));

        recordPayment(store, missingPayment, START);
        jdbc.update("UPDATE customer_order SET payment_status='REFUNDED' WHERE order_id=?", missingPayment);
        assertUnavailable(summary(new Window(START, END)));
    }

    @Test
    void payAtPickupCompletionCountsAsPaymentAndCompletionEvidence() {
        Instant pickup = START.plusSeconds(600);
        long orderId = order(store, "COMPLETED", "PAID", pickup, "100.00");
        jdbc.update("""
                INSERT INTO customer_order_status_history(store_id,order_id,actor_user_id,actor_type,
                  from_status,to_status,idempotency_key,created_at) VALUES (?,?,?,'USER','PENDING_PAYMENT','COMPLETED',?,?)
                """, store.storeId(), orderId, store.adminId(), "pickup-" + orderId, timestamp(pickup));

        Revenue result = summary(new Window(START, END));

        assertThat(result.complete()).isTrue();
        assertThat(result.storeRevenue()).isEqualByComparingTo("100.00");
        assertThat(result.completedPaidOrders()).isEqualTo(1L);
        assertThat(result.dailyRevenue()).containsExactly(day("2026-12-01", "100.00"));
    }

    @Test
    void payOnDeliveryStepsCountTheStoreAdminCompletionAsPayment() {
        Instant completed = MIDNIGHT.plusSeconds(60);
        long orderId = order(store, "COMPLETED", "PAID", completed.plusSeconds(1), "250.00");
        userTransition(orderId, "PENDING_PAYMENT", "PREPARING", START.plusSeconds(60));
        userTransition(orderId, "PREPARING", "READY", START.plusSeconds(120));
        userTransition(orderId, "READY", "COMPLETED", completed);

        Revenue result = summary(new Window(START, END));

        assertThat(result.complete()).isTrue();
        assertThat(result.storeRevenue()).isEqualByComparingTo("250.00");
        assertThat(result.completedPaidOrders()).isEqualTo(1L);
        assertThat(result.dailyRevenue()).containsExactly(day("2026-12-02", "250.00"));
    }

    @Test
    void transferOrderWithoutSettlementEvidenceStaysUnavailableEvenWithStaffCompletion() {
        long orderId = order(store, "COMPLETED", "PAID", MIDNIGHT, "2000.00");
        userTransition(orderId, "CONFIRMED", "PREPARING", START);
        userTransition(orderId, "PREPARING", "READY", START.plusSeconds(60));
        userTransition(orderId, "READY", "COMPLETED", MIDNIGHT);

        assertUnavailable(summary(new Window(START, END)));
    }

    @Test
    void missingCompletionEvidenceMakesTheWholeResultUnavailable() {
        long missingCompletion = order(store, "COMPLETED", "PAID", null, "2000.00");
        recordPayment(store, missingCompletion, START);

        assertUnavailable(summary(new Window(START, END)));
    }

    @Test
    void missingEvidenceOutsideThePossibleRecognitionWindowLeavesKnownZeroAvailable() {
        order(store, "COMPLETED", "PAID", END.plusSeconds(1), "2000.00");
        long after = order(store, "COMPLETED", "PAID", null, "2000.00");
        recordPayment(store, after, END.plusSeconds(1));

        Revenue result = summary(new Window(START, END));

        assertThat(result.complete()).isTrue();
        assertThat(result.storeRevenue()).isEqualByComparingTo("0.00");
        assertThat(result.completedPaidOrders()).isZero();
    }

    private Revenue summary(Window... windows) {
        return revenue.summarize(store.storeId(), List.of(windows), AS_OF, ZONE);
    }

    private static void assertUnavailable(Revenue result) {
        assertThat(result.complete()).isFalse();
        assertThat(result.storeRevenue()).isNull();
        assertThat(result.completedPaidOrders()).isNull();
        assertThat(result.dailyRevenue()).isNull();
    }

    private static DailyRevenue day(String date, String amount) {
        return new DailyRevenue(LocalDate.parse(date), new BigDecimal(amount));
    }

    private Fixture store() {
        String slug = "revenue-" + UUID.randomUUID();
        jdbc.update("INSERT INTO store(name,slug,status) VALUES (?,?,'ACTIVE')", slug, slug);
        int storeId = jdbc.queryForObject("SELECT store_id FROM store WHERE slug=?", Integer.class, slug);
        int adminId = users.createPendingUser("Revenue admin", UUID.randomUUID() + "@example.test",
                "STORE_ADMIN", storeId, null, null).id();
        int customerId = users.createPendingUser("Revenue customer", UUID.randomUUID() + "@example.test",
                "END_CUSTOMER", null, null, null).id();
        jdbc.update("INSERT INTO shopping_cart(store_id,customer_user_id) VALUES (?,?)", storeId, customerId);
        long cartId = jdbc.queryForObject("SELECT cart_id FROM shopping_cart WHERE store_id=?", Long.class, storeId);
        return new Fixture(storeId, adminId, customerId, cartId);
    }

    private long completed(Fixture fixture, Instant paidAt, Instant historyAt, Instant completedAt, String total) {
        long orderId = order(fixture, "COMPLETED", "PAID", completedAt, total);
        recordPayment(fixture, orderId, paidAt);
        if (historyAt != null) {
            jdbc.update("""
                    INSERT INTO customer_order_status_history(store_id,order_id,actor_user_id,actor_type,
                      from_status,to_status,idempotency_key,created_at) VALUES (?,?,?,'USER','READY','COMPLETED',?,?)
                    """, fixture.storeId(), orderId, fixture.adminId(), "complete-" + orderId, timestamp(historyAt));
        }
        return orderId;
    }

    private long order(Fixture fixture, String fulfillment, String payment, Instant completedAt, String total) {
        BigDecimal amount = new BigDecimal(total);
        BigDecimal paid = "PAID".equals(payment) ? amount : BigDecimal.ZERO;
        var created = timestamp(START.minusSeconds(3600));
        var expires = timestamp(AS_OF);
        jdbc.update("""
                INSERT INTO checkout_quote(store_id,customer_user_id,cart_id,cart_version,subtotal,savings,total_amount,
                  status,quoted_at,expires_at) VALUES (?,?,?,0,?,100.00,?,'CONSUMED',?,?)
                """, fixture.storeId(), fixture.customerId(), fixture.cartId(), amount, amount, created, expires);
        long quoteId = jdbc.queryForObject("SELECT MAX(quote_id) FROM checkout_quote WHERE store_id=?", Long.class,
                fixture.storeId());
        String key = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO customer_order(store_id,customer_user_id,quote_id,idempotency_key,fulfillment_status,
                  payment_status,subtotal,savings,total_amount,paid_amount,created_at,expires_at,completed_at)
                VALUES (?,?,?,?,?,?,?,100.00,?,?,?,?,?)
                """, fixture.storeId(), fixture.customerId(), quoteId, key, fulfillment, payment, amount, amount, paid,
                created, expires, completedAt == null ? null : timestamp(completedAt));
        return jdbc.queryForObject("SELECT order_id FROM customer_order WHERE idempotency_key=?", Long.class, key);
    }

    private void userTransition(long orderId, String from, String to, Instant at) {
        jdbc.update("""
                INSERT INTO customer_order_status_history(store_id,order_id,actor_user_id,actor_type,
                  from_status,to_status,idempotency_key,created_at) VALUES (?,?,?,'USER',?,?,?,?)
                """, store.storeId(), orderId, store.adminId(), from, to, from + "-" + to + "-" + orderId, timestamp(at));
    }

    private void recordPayment(Fixture fixture, long orderId, Instant at) {
        jdbc.update("""
                INSERT INTO customer_order_status_history(store_id,order_id,actor_type,from_status,
                  to_status,idempotency_key,created_at) VALUES (?,?,'SYSTEM','PENDING_PAYMENT','CONFIRMED',?,?)
                """, fixture.storeId(), orderId, "payment-" + orderId, timestamp(at));
    }

    private void refund(long orderId, String amount, Instant at, String payment) {
        String key = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO manual_refund(store_id,order_id,actor_user_id,amount,reason,reference,idempotency_key,
                  created_at) VALUES (?,?,?,?,'test refund',?,?,?)
                """, store.storeId(), orderId, store.adminId(), new BigDecimal(amount), key, key, timestamp(at));
        jdbc.update("UPDATE customer_order SET payment_status=? WHERE store_id=? AND order_id=?",
                payment, store.storeId(), orderId);
    }

    private void addF04Copy(long orderId, Instant at, String amount) {
        jdbc.update("""
                INSERT INTO sales_transaction(store_id,source_system,source_order_id,occurred_at,status,
                  f03_eligible,total_amount,content_sha256) VALUES (?,'F12',?,?,'COMPLETED',TRUE,?,?)
                """, store.storeId(), Long.toString(orderId), timestamp(at), new BigDecimal(amount), "c".repeat(64));
    }

    private static Timestamp timestamp(Instant at) {
        return Timestamp.from(at);
    }

    private record Fixture(int storeId, int adminId, int customerId, long cartId) {}
}
