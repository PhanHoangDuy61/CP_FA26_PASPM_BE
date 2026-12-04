package vn.edu.fpt.paspm.storefront.checkout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class CheckoutDemoSettlementGuardTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:mysql://db:56129/paspm_checkout_demo_20261204",
            "jdbc:mysql://127.0.0.1.attacker.test:56129/paspm_checkout_demo_20261204",
            "jdbc:mysql://localhost:56129/paspm_checkout_demo_20261204",
            "jdbc:mysql://127.0.0.1:3306/paspm",
            "jdbc:mysql://127.0.0.1:56129/paspm_checkout_demo_20261204?allowLoadLocalInfile=true",
            "jdbc:mysql://127.0.0.1:56129,db:56129/paspm_checkout_demo_20261204",
            "jdbc:mysql://127.0.0.1:99999/paspm_checkout_demo_20261204"
    })
    void rejectsUnsafeDatabaseAddress(String url) {
        var env = fixtureEnvironment();
        env.put("PASPM_DEMO_MYSQL_URL", url);
        assertThrows(IllegalArgumentException.class, () -> CheckoutDemoSettlementRunner.Settings.read(env));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PASPM_DEMO_SETTLEMENT_APPROVED", "PASPM_DEMO_FIXTURE_ID",
            "PASPM_DEMO_STORE_SLUG", "PASPM_DEMO_ORDER_ID", "PASPM_DEMO_ATTEMPT_ID",
            "PASPM_DEMO_MYSQL_USER", "PASPM_DEMO_MYSQL_PASSWORD"})
    void refusesMissingExplicitApprovalAndFixtureIdentity(String key) {
        var env = fixtureEnvironment();
        env.remove(key);
        assertThrows(IllegalArgumentException.class, () -> CheckoutDemoSettlementRunner.Settings.read(env));
    }

    @Test
    void identifiesApprovedDisposableSchemaAndExactAttempt() {
        var settings = CheckoutDemoSettlementRunner.Settings.read(fixtureEnvironment());
        assertEquals("paspm_checkout_demo_20261204", settings.schema());
        assertEquals("demo-store", settings.storeSlug());
        assertEquals(12L, settings.orderId());
        assertEquals(13L, settings.attemptId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"marker-missing", "marker-unmatched", "foreign-store", "external-bank", "foreign-order",
            "reservation-expired", "attempt-expired"})
    void refusesUnsafeDatabaseStateBeforeCallingSettlement(String state) {
        String schema = "paspm_checkout_demo_" + UUID.randomUUID().toString().replace("-", "");
        var env = fixtureEnvironment();
        env.put("PASPM_DEMO_MYSQL_URL", "jdbc:mysql://127.0.0.1:56129/" + schema);
        var settings = CheckoutDemoSettlementRunner.Settings.read(env);
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:" + schema + ";MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1", "sa", ""));
        createGuardFixture(jdbc, settings);
        String expected = switch (state) {
            case "marker-missing" -> {
                jdbc.update("DELETE FROM paspm_checkout_demo_fixture");
                yield "Exactly one provisioned demo Store is required";
            }
            case "marker-unmatched" -> {
                jdbc.update("UPDATE paspm_checkout_demo_fixture SET fixture_id='wrong'");
                yield "Fixture identity and active demo Store must match";
            }
            case "foreign-store" -> {
                jdbc.update("UPDATE store SET slug='different-store'");
                yield "Fixture identity and active demo Store must match";
            }
            case "external-bank" -> {
                jdbc.update("UPDATE store_payment_account SET bank_code='EXTERNAL'");
                yield "Only a TESTBANK receiving account is accepted";
            }
            case "foreign-order" -> {
                jdbc.update("UPDATE customer_order SET store_id=2");
                yield "Order, payment attempt and reservation must belong to the designated demo Store and customer";
            }
            case "reservation-expired" -> {
                jdbc.update("UPDATE inventory_reservation SET expires_at=CURRENT_TIMESTAMP - INTERVAL '1' HOUR");
                yield "Order must be unpaid and pending with an unexpired payment attempt and an active reservation";
            }
            case "attempt-expired" -> {
                jdbc.update("UPDATE payment_attempt SET expires_at=CURRENT_TIMESTAMP - INTERVAL '1' HOUR");
                yield "Order must be unpaid and pending with an unexpired payment attempt and an active reservation";
            }
            default -> throw new IllegalArgumentException("Unknown test case");
        };

        var checkout = mock(CheckoutService.class);
        var refusal = assertThrows(IllegalArgumentException.class,
                () -> CheckoutDemoSettlementRunner.settle(jdbc, checkout, settings));
        assertEquals(expected, refusal.getMessage());
        verifyNoInteractions(checkout);
    }

    private static void createGuardFixture(JdbcTemplate jdbc, CheckoutDemoSettlementRunner.Settings settings) {
        jdbc.execute("CREATE TABLE store(store_id INT, slug VARCHAR(80), status VARCHAR(16))");
        jdbc.execute("CREATE TABLE paspm_checkout_demo_fixture(fixture_id VARCHAR(36), store_id INT)");
        jdbc.execute("CREATE TABLE store_payment_account(store_id INT, bank_code VARCHAR(32), account_number VARCHAR(64))");
        jdbc.execute("""
                CREATE TABLE payment_attempt(
                    payment_attempt_id BIGINT, store_id INT, order_id BIGINT, customer_user_id INT,
                    transfer_reference VARCHAR(80), amount DECIMAL(24,2), status VARCHAR(20),
                    expires_at TIMESTAMP, provider_transaction_id VARCHAR(128))
                """);
        jdbc.execute("""
                CREATE TABLE customer_order(
                    store_id INT, order_id BIGINT, customer_user_id INT, total_amount DECIMAL(24,2),
                    fulfillment_status VARCHAR(20), payment_status VARCHAR(20), expires_at TIMESTAMP)
                """);
        jdbc.execute("CREATE TABLE inventory_reservation(store_id INT, order_id BIGINT, status VARCHAR(16), expires_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE sepay_webhook_event(provider_transaction_id VARCHAR(128), store_id INT, "
                + "direction VARCHAR(16), account_number VARCHAR(64), transfer_reference VARCHAR(80), "
                + "amount DECIMAL(24,2), status VARCHAR(20), payload_sha256 CHAR(64))");
        jdbc.update("INSERT INTO store VALUES (1,?,'ACTIVE')", settings.storeSlug());
        jdbc.update("INSERT INTO paspm_checkout_demo_fixture VALUES (?,1)", settings.fixtureId());
        jdbc.update("INSERT INTO store_payment_account VALUES (1,'TESTBANK','synthetic-account')");
        jdbc.update("""
                INSERT INTO payment_attempt VALUES (?,1,?,7,'F12-SYNTHETIC',55,'PENDING',
                    CURRENT_TIMESTAMP + INTERVAL '1' HOUR,NULL)
                """, settings.attemptId(), settings.orderId());
        jdbc.update("""
                INSERT INTO customer_order VALUES (1,?,7,55,'PENDING_PAYMENT','UNPAID',
                    CURRENT_TIMESTAMP + INTERVAL '1' HOUR)
                """, settings.orderId());
        jdbc.update("INSERT INTO inventory_reservation VALUES (1,?,'HELD',CURRENT_TIMESTAMP + INTERVAL '1' HOUR)",
                settings.orderId());
    }

    private static Map<String, String> fixtureEnvironment() {
        return new HashMap<>(Map.of(
                "PASPM_DEMO_SETTLEMENT_APPROVED", "true",
                "PASPM_DEMO_MYSQL_URL", "jdbc:mysql://127.0.0.1:56129/paspm_checkout_demo_20261204",
                "PASPM_DEMO_MYSQL_USER", "fixture",
                "PASPM_DEMO_MYSQL_PASSWORD", "fixture-value",
                "PASPM_DEMO_FIXTURE_ID", "7ab05cf2-99cd-473b-bcbf-cc5ca13215c4",
                "PASPM_DEMO_STORE_SLUG", "demo-store",
                "PASPM_DEMO_ORDER_ID", "12",
                "PASPM_DEMO_ATTEMPT_ID", "13"));
    }
}
