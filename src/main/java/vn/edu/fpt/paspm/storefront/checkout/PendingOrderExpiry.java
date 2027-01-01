package vn.edu.fpt.paspm.storefront.checkout;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.dao.TransientDataAccessException;

@Component
public class PendingOrderExpiry {
    private final JdbcTemplate jdbc;
    private final CheckoutService checkout;

    public PendingOrderExpiry(JdbcTemplate jdbc, CheckoutService checkout) {
        this.jdbc = jdbc;
        this.checkout = checkout;
    }

    private record Candidate(int store, long id) {}

    @Scheduled(initialDelay = 30000, fixedDelay = 30000)
    public void sweep() {
        var candidates = jdbc.query("""
                SELECT store_id, order_id FROM customer_order
                WHERE fulfillment_status='PENDING_PAYMENT' AND expires_at<=CURRENT_TIMESTAMP(6)
                ORDER BY expires_at,order_id LIMIT 100
                """, (rs,n) -> new Candidate(rs.getInt(1),rs.getLong(2)));
        for (var row : candidates) {
            try {
                // Each call locks and rechecks one order in its own transaction.
                checkout.expirePending(row.store(), row.id());
            } catch (TransientDataAccessException contention) {
                // A concurrent settlement may hold the payment attempt. Retry if still pending next sweep.
            }
        }
    }
}
