package vn.edu.fpt.paspm.dashboard;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.TreeMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class CampaignRevenue {
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    record Window(Instant startAt, Instant endAt) {
        boolean contains(Instant at) {
            return !at.isBefore(startAt) && (endAt == null || at.isBefore(endAt));
        }
    }

    record DailyRevenue(LocalDate date, BigDecimal revenue) {}

    record Revenue(boolean complete, BigDecimal storeRevenue, Long completedPaidOrders, List<DailyRevenue> dailyRevenue) {}

    private record OrderEvidence(Instant createdAt, Instant paidAt, Instant completedAt, Instant firstRefundAt,
            String paymentStatus, BigDecimal total, BigDecimal paid, BigDecimal allRefunds, BigDecimal refundsAsOf) {
        boolean hasConsistentAmounts() {
            if (total.signum() <= 0 || paid.compareTo(total) != 0
                    || (firstRefundAt != null && firstRefundAt.isBefore(paidAt))) {
                return false;
            }
            return switch (paymentStatus) {
                case "PAID" -> allRefunds.signum() == 0;
                case "PARTIALLY_REFUNDED" -> allRefunds.signum() > 0 && allRefunds.compareTo(paid) < 0;
                case "REFUNDED" -> allRefunds.compareTo(paid) == 0;
                default -> false;
            };
        }
    }

    private final JdbcTemplate jdbc;

    CampaignRevenue(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Revenue summarize(int storeId, List<Window> windows, Instant asOf, ZoneId zone) {
        var observableWindows = windows.stream()
                .filter(window -> !window.startAt().isAfter(asOf)
                        && (window.endAt() == null || window.startAt().isBefore(window.endAt())))
                .toList();
        if (observableWindows.isEmpty()) return new Revenue(true, ZERO, 0L, List.of());

        Instant latestOrderCreatedAt = observableWindows.stream()
                .map(window -> window.endAt() == null || window.endAt().isAfter(asOf) ? asOf : window.endAt())
                .max(Instant::compareTo).orElseThrow();
        var daily = new TreeMap<LocalDate, BigDecimal>();
        BigDecimal total = ZERO;
        long count = 0;
        for (var order : orderEvidence(storeId, asOf, latestOrderCreatedAt)) {
            Instant paidAt = order.paidAt();
            Instant completedAt = order.completedAt();
            if (paidAt == null || completedAt == null) {
                Instant earliest = latest(order.createdAt(), latest(paidAt, completedAt));
                boolean couldBeRecognized = !earliest.isAfter(asOf) && observableWindows.stream()
                        .anyMatch(window -> window.endAt() == null || earliest.isBefore(window.endAt()));
                if (couldBeRecognized) return unavailable();
                continue;
            }

            Instant recognizedAt = latest(paidAt, completedAt);
            if (recognizedAt.isAfter(asOf) || observableWindows.stream().noneMatch(window -> window.contains(recognizedAt))) {
                continue;
            }
            if (paidAt.isBefore(order.createdAt()) || completedAt.isBefore(order.createdAt()) || !order.hasConsistentAmounts()) {
                return unavailable();
            }

            BigDecimal net = order.total().subtract(order.refundsAsOf());
            total = total.add(net);
            count++;
            daily.merge(recognizedAt.atZone(zone).toLocalDate(), net, BigDecimal::add);
        }
        return new Revenue(true, total, count,
                daily.entrySet().stream().map(entry -> new DailyRevenue(entry.getKey(), entry.getValue())).toList());
    }

    private List<OrderEvidence> orderEvidence(int storeId, Instant asOf, Instant latestOrderCreatedAt) {
        // Transfer orders record accepted settlement as a SYSTEM PENDING_PAYMENT -> CONFIRMED transition.
        // Pay-at-pickup orders (DEC-20261208-01, DEC-20261219-01) leave PENDING_PAYMENT through a USER
        // transition while unpaid and are paid by the Store Admin completion, so that completion is also
        // their payment evidence. The staff completion transition takes precedence over the later
        // timestamp recorded by the same transaction on the order.
        return jdbc.query("""
                SELECT o.created_at,
                    COALESCE(p.created_at, CASE WHEN EXISTS (SELECT 1 FROM customer_order_status_history u
                        WHERE u.store_id=o.store_id AND u.order_id=o.order_id AND u.actor_type='USER'
                          AND u.from_status='PENDING_PAYMENT' AND u.to_status IN ('PREPARING','COMPLETED'))
                      THEN (SELECT MIN(c.created_at) FROM customer_order_status_history c
                        WHERE c.store_id=o.store_id AND c.order_id=o.order_id AND c.actor_type='USER'
                          AND c.to_status='COMPLETED') END) AS paid_at,
                    COALESCE((SELECT MIN(c.created_at) FROM customer_order_status_history c
                        WHERE c.store_id=o.store_id AND c.order_id=o.order_id AND c.actor_type='USER'
                          AND c.from_status IN ('READY','PENDING_PAYMENT') AND c.to_status='COMPLETED'),
                      o.completed_at) AS completed_at,
                    MIN(r.created_at) AS first_refund_at, o.payment_status, o.total_amount, o.paid_amount,
                    COALESCE(SUM(r.amount), 0) AS all_refunds,
                    SUM(CASE WHEN r.created_at<=? THEN r.amount ELSE 0 END) AS refunds_as_of
                FROM customer_order o
                LEFT JOIN customer_order_status_history p ON p.store_id=o.store_id AND p.order_id=o.order_id
                    AND p.idempotency_key=CONCAT('payment-',o.order_id)
                    AND p.actor_type='SYSTEM' AND p.from_status='PENDING_PAYMENT' AND p.to_status='CONFIRMED'
                LEFT JOIN manual_refund r ON r.store_id=o.store_id AND r.order_id=o.order_id
                WHERE o.store_id=? AND o.fulfillment_status='COMPLETED'
                    AND o.payment_status IN ('PAID','PARTIALLY_REFUNDED','REFUNDED') AND o.created_at<=?
                GROUP BY o.store_id, o.order_id, o.created_at, p.created_at, o.completed_at,
                    o.payment_status, o.total_amount, o.paid_amount
                """, (rs, row) -> new OrderEvidence(instant(rs, "created_at"), instant(rs, "paid_at"),
                        instant(rs, "completed_at"), instant(rs, "first_refund_at"), rs.getString("payment_status"),
                        rs.getBigDecimal("total_amount"), rs.getBigDecimal("paid_amount"),
                        rs.getBigDecimal("all_refunds"), rs.getBigDecimal("refunds_as_of")),
                Timestamp.from(asOf), storeId, Timestamp.from(latestOrderCreatedAt));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static Instant latest(Instant first, Instant second) {
        if (first == null) return second;
        return second == null || first.isAfter(second) ? first : second;
    }

    private static Revenue unavailable() {
        return new Revenue(false, null, null, null);
    }
}
