package vn.edu.fpt.paspm.utility;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import vn.edu.fpt.paspm.common.ApiException;

@Repository
public class UtilityProductRepository {
    /** Live product facts used by W2 scoring and F06 eligibility. The legacy scoring columns were dropped by V26. */
    public record Product(int id,boolean requiresExpiry,String status, BigDecimal stockPriority, long priorityVersion) {}
    private static final String COLUMNS="product_id,requires_expiry,status,stock_priority,stock_priority_version";
    private final RowMapper<Product> mapper=(rs,row)->new Product(rs.getInt(1),rs.getBoolean(2),rs.getString(3),rs.getBigDecimal(4),rs.getLong(5));
    private final JdbcTemplate jdbc;
    public UtilityProductRepository(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public Product product(int storeId,int id) {
        return jdbc.query("SELECT "+COLUMNS+" FROM product WHERE store_id=? AND product_id=?",mapper,storeId,id)
            .stream().findFirst().orElseThrow(()->new ApiException(404,"Product not found"));
    }
    public void savePriority(int store, int id, int actor, UtilityContracts.StockPriorityUpdate update) {
        int changed = jdbc.update("""
            UPDATE product SET stock_priority=?, stock_priority_version=stock_priority_version+1,
                stock_priority_updated_by=?, stock_priority_updated_at=CURRENT_TIMESTAMP(6)
            WHERE store_id=? AND product_id=? AND deleted_at IS NULL AND requires_expiry=FALSE
                AND stock_priority_version=?
            """, update.stockPriority(), actor, store, id, update.expectedVersion());
        if (changed == 0) {
            var current = jdbc.query("SELECT requires_expiry FROM product WHERE store_id=? AND product_id=? AND deleted_at IS NULL",
                (rs, row) -> rs.getBoolean(1), store, id).stream().findFirst()
                .orElseThrow(() -> new ApiException(404, "Product not found"));
            if (current) throw new ApiException(400, "Stock priority requires a product without required expiry");
            throw new ApiException(409, "Stock priority version conflict");
        }
    }

    public List<Product> pushCandidates(int storeId,Integer productId) {
        // W2: push days live on inventory batches.
        String sql="SELECT "+COLUMNS+" FROM product WHERE store_id=? AND status='ACTIVE' AND requires_expiry=TRUE";
        return productId==null?jdbc.query(sql+" ORDER BY product_id",mapper,storeId)
            :jdbc.query(sql+" AND product_id=?",mapper,storeId,productId);
    }
    /** Batches for the W2 FEFO simulation, including the Store Admin's push day. */
    public List<ExpiryRiskCalculator.Batch> riskBatches(int storeId,int productId) {
        return jdbc.query("SELECT b.batch_id,b.push_day,b.expiry_date,b.remaining_quantity,b.status FROM inventory_batch b JOIN product p ON p.product_id=b.product_id WHERE p.store_id=? AND b.product_id=? ORDER BY b.batch_id",
            (rs,row)->new ExpiryRiskCalculator.Batch(rs.getInt(1),rs.getObject(2,LocalDate.class),rs.getObject(3,LocalDate.class),rs.getLong(4),rs.getString(5)),storeId,productId);
    }
    /** All remaining units, also of expired or inactive batches: the Stock column of the product list. */
    public long stockOnHand(int storeId,int productId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(b.remaining_quantity),0) FROM inventory_batch b JOIN product p ON p.product_id=b.product_id WHERE p.store_id=? AND b.product_id=?",
            Long.class,storeId,productId);
    }
    /** v(i) numerator for one product: units of COMPLETED, F03-eligible transactions in [fromInclusive, toExclusive). */
    public long unitsSold(int storeId,int productId,java.time.Instant fromInclusive,java.time.Instant toExclusive) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(i.quantity),0) FROM sales_transaction t JOIN transaction_item i ON i.store_id=t.store_id AND i.transaction_id=t.transaction_id WHERE t.store_id=? AND i.product_id=? AND t.status='COMPLETED' AND t.f03_eligible=TRUE AND t.occurred_at>=? AND t.occurred_at<?",
            Long.class,storeId,productId,java.sql.Timestamp.from(fromInclusive),java.sql.Timestamp.from(toExclusive));
    }
    public List<ExpiryScoreCalculator.Batch> batches(int storeId,int productId) {
        return jdbc.query("SELECT b.batch_id,b.expiry_date,b.remaining_quantity,b.status,b.received_at FROM inventory_batch b JOIN product p ON p.product_id=b.product_id WHERE p.store_id=? AND b.product_id=? ORDER BY b.expiry_date,b.received_at,b.batch_id",
            (rs,row)->new ExpiryScoreCalculator.Batch(rs.getInt(1),rs.getObject(2,LocalDate.class),rs.getLong(3),rs.getString(4),
                java.util.Objects.requireNonNull(rs.getObject(5,java.time.LocalDateTime.class),"inventory_batch.received_at is required")),storeId,productId);
    }
}
