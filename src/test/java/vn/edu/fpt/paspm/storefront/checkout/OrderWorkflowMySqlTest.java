package vn.edu.fpt.paspm.storefront.checkout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.edu.fpt.paspm.deployment.MySqlTestDatabase;

@EnabledIfSystemProperty(named = "paspm.test.mysql", matches = "true")
class OrderWorkflowMySqlTest extends OrderStatusTransitionIntegrationTest {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        MySqlTestDatabase.create().register(registry);
    }

    @Test
    void anOrderStartedWhileTheSweepWaitsForItStaysOpenAndLaterOrdersClose() throws Exception {
        long started = unpaidOrder(1), later = unpaidOrder(1);
        overdueSince(started, 7200);
        overdueSince(later, 7000);
        CompletableFuture<Void> sweep;
        try (var connection = jdbc.getDataSource().getConnection(); var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.executeUpdate("UPDATE customer_order SET fulfillment_status='PREPARING',version=version+1 WHERE order_id=" + started);
            sweep = CompletableFuture.runAsync(expiry::sweep);
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (jdbc.queryForObject("SELECT COUNT(*) FROM performance_schema.data_lock_waits", Integer.class) == 0) {
                assertTrue(System.nanoTime() < end, "the sweep waits for the locked order");
                Thread.sleep(20);
            }
            assertEquals("PENDING_PAYMENT", storedStatus(later));
            connection.commit();
            connection.setAutoCommit(true);
        }
        sweep.get(20, TimeUnit.SECONDS);
        assertEquals(List.of("PREPARING", "EXPIRED"), List.of(storedStatus(started), storedStatus(later)));
        assertEquals(List.of(0, 101), List.of(expiryRecords(started), expiryRecords(later)));
        assertEquals("HELD", reservationStatus(started));
    }

    @Test
    void storeFiltersReadOnlyThePageTheyShow() throws Exception {
        long source = unpaidOrder(1);
        var ids = copies(source, 600);
        var all = List.of("PENDING_PAYMENT", "CONFIRMED", "PREPARING", "READY", "COMPLETED", "CANCELLED", "EXPIRED");
        for (int n = 0; n < ids.size(); n++) {
            jdbc.update("UPDATE customer_order SET fulfillment_status=? WHERE order_id=?", all.get(n % 7), ids.get(n));
        }
        jdbc.execute("ANALYZE TABLE customer_order");
        for (String status : all) {
            jdbc.execute("TRUNCATE TABLE performance_schema.events_statements_summary_by_digest");
            mvc.perform(get("/api/store/orders?pageSize=5&status=" + status).header("Authorization", "Bearer " + admin))
                    .andExpect(status().isOk());
            long rows = jdbc.queryForObject("""
                    SELECT MAX(SUM_ROWS_EXAMINED) FROM performance_schema.events_statements_summary_by_digest
                    WHERE SCHEMA_NAME=DATABASE() AND DIGEST_TEXT LIKE '%customer_order%OFFSET%'
                    """, Long.class);
            assertTrue(rows > 0 && rows < 50, status + " read " + rows + " rows");
        }
    }
}
