package vn.edu.fpt.paspm.storefront.checkout;

import java.sql.Timestamp;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

@Component
public class PendingOrderExpiry {
    private static final Logger log = LoggerFactory.getLogger(PendingOrderExpiry.class);
    private static final int PAGE = 100;
    private static final int LIMIT = 1000;
    private final JdbcTemplate jdbc;
    private final CheckoutService checkout;
    /** Where the next sweep continues after one that reached its limit; null starts at the oldest order. */
    private Candidate resume;

    public PendingOrderExpiry(JdbcTemplate jdbc, CheckoutService checkout) {
        this.jdbc = jdbc;
        this.checkout = checkout;
    }

    private record Candidate(int store, long id, Timestamp expiresAt) {}

    @Scheduled(initialDelay = 30000, fixedDelay = 30000)
    public void sweep() {
        sweep(PAGE, LIMIT);
    }

    /** Reads past orders that cannot be closed, so that they never hide a newer one. */
    synchronized void sweep(int pageSize, int limit) {
        var last = resume;
        resume = null;
        for (int read = 0; read < limit; ) {
            var after = last == null ? Timestamp.from(Instant.EPOCH.plusSeconds(1)) : last.expiresAt();
            var page = jdbc.query("""
                    SELECT store_id,order_id,expires_at FROM customer_order
                    WHERE fulfillment_status='PENDING_PAYMENT' AND expires_at<=CURRENT_TIMESTAMP(6)
                      AND expires_at>=? AND (expires_at>? OR order_id>?)
                    ORDER BY expires_at,order_id LIMIT ?
                    """, (rs,n) -> new Candidate(rs.getInt(1),rs.getLong(2),rs.getTimestamp(3)),
                    after, after, last == null ? 0 : last.id(), Math.min(pageSize, limit - read));
            if (page.isEmpty()) return;
            for (var row : page) {
                try {
                    // Each call locks and rechecks one order in its own transaction.
                    checkout.expirePending(row.store(), row.id());
                } catch (CannotCreateTransactionException | CannotGetJdbcConnectionException unavailable) {
                    // The database is unreachable, which says nothing about this order. Waiting once per order would take hours.
                    log.warn("Overdue orders were not all checked because the database is unavailable.");
                    return;
                } catch (RuntimeException failed) {
                    // The next sweep tries this order again. The cause may quote customer data, so it stays out of the log.
                    log.warn("Could not close overdue order {} of Store {}.", row.id(), row.store());
                }
            }
            last = page.get(page.size() - 1);
            read += page.size();
        }
        resume = last;
    }
}
