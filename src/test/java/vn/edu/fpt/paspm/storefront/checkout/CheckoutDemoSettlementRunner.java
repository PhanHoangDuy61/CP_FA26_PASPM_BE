package vn.edu.fpt.paspm.storefront.checkout;

import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.fpt.paspm.storefront.StorefrontRepository;
import vn.edu.fpt.paspm.storefront.cart.CartService;
import vn.edu.fpt.paspm.storefront.checkout.CheckoutService.TransferResult;
import vn.edu.fpt.paspm.storefront.checkout.CheckoutService.VerifiedTransfer;

/** Run explicitly with -Dtest=CheckoutDemoSettlementRunner against a provisioned local fixture. */
class CheckoutDemoSettlementRunner {
    private static final String SYNTHETIC_BANK = "TESTBANK";
    private static final Pattern LOCAL_DEMO_URL =
            Pattern.compile("jdbc:mysql://127\\.0\\.0\\.1:([1-9][0-9]{0,4})/(paspm_checkout_demo_[a-z0-9_]{1,38})");
    private static final String STORE_ZONE = "Asia/Ho_Chi_Minh";

    @Test
    void settleApprovedDemoOrder() {
        var env = System.getenv();
        var settings = Settings.read(env);
        var dataSource = new DriverManagerDataSource(
                settings.url() + "?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
                env.get("PASPM_DEMO_MYSQL_USER"), env.get("PASPM_DEMO_MYSQL_PASSWORD"));
        var jdbc = new JdbcTemplate(dataSource);
        var transactions = new TransactionTemplate(new JdbcTransactionManager(dataSource));
        // Only settlement is used. The transaction template supplies the same JDBC transaction boundary.
        var checkout = new CheckoutService(jdbc, mock(CartService.class), mock(StorefrontRepository.class), STORE_ZONE);
        var result = transactions.execute(status -> {
            var transfer = settle(jdbc, checkout, settings);
            require("PROCESSED".equals(transfer.status()), "Demo transfer did not settle through the checkout service");
            return transfer;
        });
        if (result == null) throw new IllegalStateException("Demo settlement returned no result");
        System.out.printf("SIMULATED_F12_TRANSFER orderId=%d attemptId=%d eventId=%d status=%s duplicate=%s%n",
                settings.orderId(), settings.attemptId(), result.eventId(), result.status(), result.duplicate());
    }

    static TransferResult settle(JdbcTemplate jdbc, CheckoutService checkout, Settings settings) {
        require(settings.schema().equals(jdbc.queryForObject("SELECT DATABASE()", String.class)),
                "The connected schema does not match the approved demo schema");
        var fixture = only(jdbc.query("""
                SELECT f.fixture_id,f.store_id,s.slug,s.status
                FROM paspm_checkout_demo_fixture f JOIN store s ON s.store_id=f.store_id
                FOR UPDATE
                """, (rs, row) -> new Fixture(rs.getString(1), rs.getInt(2), rs.getString(3), rs.getString(4))),
                "Exactly one provisioned demo Store is required");
        require(fixture.id().equals(settings.fixtureId()) && fixture.slug().equals(settings.storeSlug())
                        && "ACTIVE".equals(fixture.status()),
                "Fixture identity and active demo Store must match");

        var account = only(jdbc.query("""
                SELECT bank_code,account_number FROM store_payment_account WHERE store_id=? FOR UPDATE
                """, (rs, row) -> new Account(rs.getString(1), rs.getString(2)), fixture.storeId()),
                "Provision a synthetic receiving account for the demo Store");
        require(SYNTHETIC_BANK.equals(account.bankCode()) && !account.number().isBlank(),
                "Only a TESTBANK receiving account is accepted");

        var attempt = only(jdbc.query("""
                SELECT p.transfer_reference,p.amount,p.status,p.expires_at,p.provider_transaction_id,
                       o.total_amount,o.fulfillment_status,o.payment_status,o.expires_at,
                       r.status,r.expires_at
                FROM payment_attempt p
                JOIN customer_order o ON o.store_id=p.store_id AND o.order_id=p.order_id
                    AND o.customer_user_id=p.customer_user_id
                JOIN inventory_reservation r ON r.store_id=o.store_id AND r.order_id=o.order_id
                WHERE p.store_id=? AND p.order_id=? AND p.payment_attempt_id=?
                FOR UPDATE
                """, (rs, row) -> new Attempt(rs.getString(1), rs.getBigDecimal(2), rs.getString(3),
                rs.getTimestamp(4).toInstant(), rs.getString(5), rs.getBigDecimal(6), rs.getString(7),
                rs.getString(8), rs.getTimestamp(9).toInstant(), rs.getString(10), rs.getTimestamp(11).toInstant()),
                fixture.storeId(), settings.orderId(), settings.attemptId()),
                "Order, payment attempt and reservation must belong to the designated demo Store and customer");
        require(attempt.amount().signum() > 0 && attempt.amount().compareTo(attempt.orderAmount()) == 0
                        && !attempt.reference().isBlank(),
                "Persisted amount and transfer reference must match the order");

        String eventIdentity = String.join("/", settings.fixtureId(), Integer.toString(fixture.storeId()),
                Long.toString(settings.orderId()), Long.toString(settings.attemptId()));
        String eventId = "PASPM-DEMO-F12-" + sha256(eventIdentity);
        String fingerprint = sha256(String.join("\n", eventId, "INCOMING", account.bankCode(), account.number(),
                attempt.reference(), attempt.amount().stripTrailingZeros().toPlainString()));
        var existingEvents = jdbc.query("""
                SELECT store_id,direction,account_number,transfer_reference,amount,status,payload_sha256
                FROM sepay_webhook_event WHERE provider_transaction_id=?
                """, (rs, row) -> new ExistingEvent(rs.getInt(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getBigDecimal(5), rs.getString(6), rs.getString(7)), eventId);
        if (existingEvents.isEmpty()) {
            Instant now = Instant.now();
            require("PENDING".equals(attempt.status()) && attempt.providerTransactionId() == null
                            && "PENDING_PAYMENT".equals(attempt.orderStatus()) && "UNPAID".equals(attempt.paymentStatus())
                            && "HELD".equals(attempt.reservationStatus())
                            && now.isBefore(attempt.expiresAt()) && now.isBefore(attempt.orderExpiresAt())
                            && now.isBefore(attempt.reservationExpiresAt()),
                    "Order must be unpaid and pending with an unexpired payment attempt and an active reservation");
        } else {
            var event = only(existingEvents, "Expected one original demo transfer");
            require(event.storeId() == fixture.storeId() && "INCOMING".equals(event.direction())
                            && account.number().equals(event.accountNumber()) && attempt.reference().equals(event.reference())
                            && attempt.amount().compareTo(event.amount()) == 0 && "PROCESSED".equals(event.status())
                            && fingerprint.equals(event.fingerprint()) && eventId.equals(attempt.providerTransactionId())
                            && "PAID".equals(attempt.status()) && "PAID".equals(attempt.paymentStatus())
                            && "CONSUMED".equals(attempt.reservationStatus()),
                    "Existing transfer does not match the original settled demo attempt");
        }
        return checkout.processVerifiedTransfer(new VerifiedTransfer(
                eventId, "INCOMING", account.bankCode(), account.number(), attempt.reference(), attempt.amount(), fingerprint));
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static void require(boolean condition, String error) {
        if (!condition) throw new IllegalArgumentException(error);
    }

    private static <T> T only(List<T> rows, String error) {
        require(rows.size() == 1, error);
        return rows.get(0);
    }

    record Settings(String url, String schema, String fixtureId, String storeSlug, long orderId, long attemptId) {
        static Settings read(Map<String, String> env) {
            require("true".equals(env.get("PASPM_DEMO_SETTLEMENT_APPROVED")), "Explicit demo settlement approval is required");
            String url = requiredValue(env, "PASPM_DEMO_MYSQL_URL");
            var local = LOCAL_DEMO_URL.matcher(url);
            require(local.matches() && Integer.parseInt(local.group(1)) <= 65535,
                    "Use a loopback TCP MySQL URL with an explicit port and a paspm_checkout_demo_ disposable schema");
            requiredValue(env, "PASPM_DEMO_MYSQL_USER");
            requiredValue(env, "PASPM_DEMO_MYSQL_PASSWORD");
            String fixture = requiredValue(env, "PASPM_DEMO_FIXTURE_ID");
            require(fixture.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}") && UUID.fromString(fixture).variant() == 2,
                    "Use the provisioned fixture UUID");
            return new Settings(url, local.group(2), fixture, requiredValue(env, "PASPM_DEMO_STORE_SLUG"),
                    positiveId(env, "PASPM_DEMO_ORDER_ID"), positiveId(env, "PASPM_DEMO_ATTEMPT_ID"));
        }

        private static String requiredValue(Map<String, String> env, String key) {
            String value = env.get(key);
            require(value != null && !value.isBlank(), "Missing setting " + key);
            return value;
        }

        private static long positiveId(Map<String, String> env, String key) {
            String value = requiredValue(env, key);
            require(value.matches("[1-9][0-9]{0,18}"), "Expected positive numeric ID for " + key);
            return Long.parseLong(value);
        }
    }

    private record Fixture(String id, int storeId, String slug, String status) {}
    private record Account(String bankCode, String number) {}
    private record Attempt(String reference, BigDecimal amount, String status, Instant expiresAt,
                           String providerTransactionId, BigDecimal orderAmount, String orderStatus,
                           String paymentStatus, Instant orderExpiresAt, String reservationStatus,
                           Instant reservationExpiresAt) {}
    private record ExistingEvent(int storeId, String direction, String accountNumber, String reference,
                                 BigDecimal amount, String status, String fingerprint) {}
}
