package vn.edu.fpt.paspm.transaction;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import vn.edu.fpt.paspm.utility.TransactionSource;

/** Supplies persisted, validated F04 sales rows to F03 without an HTTP hop. */
@Component
@Profile("!utility-fixture")
public class DatabaseTransactionSource implements TransactionSource {
    private final JdbcTemplate jdbc;
    private final ZoneId storeZone;

    public DatabaseTransactionSource(JdbcTemplate jdbc) { this(jdbc, "Asia/Ho_Chi_Minh"); }

    @Autowired
    public DatabaseTransactionSource(JdbcTemplate jdbc,
            @Value("${paspm.store-time-zone:Asia/Ho_Chi_Minh}") String storeTimeZone) {
        this.jdbc = jdbc;
        this.storeZone = ZoneId.of(storeTimeZone);
    }

    @Override
    public String sourceType() { return "F04_DATABASE_V1"; }

    @Override
    public List<PreparedTransaction> load(int storeId, LocalDate rangeStart, LocalDate rangeEnd) {
        if (rangeStart.isAfter(rangeEnd)) return List.of();
        var from = rangeStart.atStartOfDay(storeZone).toInstant();
        var toExclusive = rangeEnd.plusDays(1).atStartOfDay(storeZone).toInstant();
        Map<Integer, TransactionRows> transactions = new LinkedHashMap<>();
        jdbc.query("""
                SELECT t.transaction_id,t.store_id,t.occurred_at,
                       i.product_id,i.quantity,i.unit_price,i.unit_cost
                FROM sales_transaction t
                JOIN transaction_item i ON i.store_id=t.store_id AND i.transaction_id=t.transaction_id
                WHERE t.store_id=? AND t.status='COMPLETED' AND t.f03_eligible=TRUE
                  AND t.occurred_at>=? AND t.occurred_at<?
                ORDER BY t.transaction_id,i.transaction_item_id
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
            int transactionId = rs.getInt("transaction_id");
            TransactionRows transaction = transactions.get(transactionId);
            if (transaction == null) {
                transaction = new TransactionRows(rs.getInt("store_id"), rs.getTimestamp("occurred_at").toInstant());
                transactions.put(transactionId, transaction);
            }
            transaction.add(new Item(rs.getInt("product_id"), rs.getInt("quantity"),
                    rs.getBigDecimal("unit_price"), rs.getBigDecimal("unit_cost"), null));
        }, storeId, java.sql.Timestamp.from(from), java.sql.Timestamp.from(toExclusive));

        List<PreparedTransaction> prepared = new ArrayList<>(transactions.size());
        transactions.forEach((id, rows) -> prepared.add(new PreparedTransaction(rows.storeId(), id,
                rows.occurredAt().atZone(storeZone).toLocalDate(), true, rows.itemsByProduct())));
        return List.copyOf(prepared);
    }

    private static final class TransactionRows {
        private final int storeId;
        private final java.time.Instant occurredAt;
        private final Map<Integer, ProductTotal> totals = new TreeMap<>();

        TransactionRows(int storeId, java.time.Instant occurredAt) {
            this.storeId = storeId;
            this.occurredAt = occurredAt;
        }

        int storeId() { return storeId; }
        java.time.Instant occurredAt() { return occurredAt; }

        void add(Item item) {
            ProductTotal total = totals.computeIfAbsent(item.productId(),
                    ignored -> new ProductTotal(item.unitPrice(), item.unitCost()));
            total.quantity += item.quantity();
            total.rows++;
            total.margin = total.margin.add(item.unitPrice().subtract(item.unitCost())
                    .multiply(java.math.BigDecimal.valueOf(item.quantity())));
        }

        List<Item> itemsByProduct() {
            List<Item> result = new ArrayList<>(totals.size());
            totals.forEach((productId, total) -> result.add(new Item(productId, total.quantity,
                    total.unitPrice, total.unitCost, total.rows > 1 ? total.margin : null)));
            return List.copyOf(result);
        }
    }

    private static final class ProductTotal {
        private final java.math.BigDecimal unitPrice;
        private final java.math.BigDecimal unitCost;
        private int quantity;
        private int rows;
        private java.math.BigDecimal margin = java.math.BigDecimal.ZERO;

        ProductTotal(java.math.BigDecimal unitPrice, java.math.BigDecimal unitCost) {
            this.unitPrice = unitPrice;
            this.unitCost = unitCost;
        }
    }
}
