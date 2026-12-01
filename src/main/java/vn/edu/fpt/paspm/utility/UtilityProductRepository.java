package vn.edu.fpt.paspm.utility;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.edu.fpt.paspm.common.ApiException;

@Repository
public class UtilityProductRepository {
    /** Live product facts used by W2 scoring and F06 eligibility. The legacy scoring columns were dropped by V26. */
    public record Product(int id,boolean requiresExpiry,String status) {}
    public record RiskFacts(Product product,List<ExpiryRiskCalculator.Batch> batches,long unitsSold) {}
    private static final int RISK_BATCH_SIZE=500;
    private static final String COLUMNS="product_id,requires_expiry,status";
    private final RowMapper<Product> mapper=(rs,row)->new Product(rs.getInt(1),rs.getBoolean(2),rs.getString(3));
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    public UtilityProductRepository(JdbcTemplate jdbc) {
        this.jdbc=jdbc;
        this.named=new NamedParameterJdbcTemplate(jdbc);
    }
    public Product product(int storeId,int id) {
        return jdbc.query("SELECT "+COLUMNS+" FROM product WHERE store_id=? AND product_id=?",mapper,storeId,id)
            .stream().findFirst().orElseThrow(()->new ApiException(404,"Product not found"));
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
    /** v(i) numerator for one product: units of COMPLETED, F03-eligible transactions in [fromInclusive, toExclusive). */
    public long unitsSold(int storeId,int productId,java.time.Instant fromInclusive,java.time.Instant toExclusive) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(i.quantity),0) FROM sales_transaction t JOIN transaction_item i ON i.store_id=t.store_id AND i.transaction_id=t.transaction_id WHERE t.store_id=? AND i.product_id=? AND t.status='COMPLETED' AND t.f03_eligible=TRUE AND t.occurred_at>=? AND t.occurred_at<?",
            Long.class,storeId,productId,java.sql.Timestamp.from(fromInclusive),java.sql.Timestamp.from(toExclusive));
    }
    /** Read the same live facts as the single-product methods, in bounded, Store-scoped queries. */
    public Map<Integer,RiskFacts> riskFacts(int storeId,Collection<Integer> productIds,Instant fromInclusive,Instant toExclusive) {
        var ids=List.copyOf(productIds);
        var facts=new HashMap<Integer,RiskFacts>();
        for(int start=0;start<ids.size();start+=RISK_BATCH_SIZE) {
            var params=Map.of("store",storeId,"ids",ids.subList(start,Math.min(start+RISK_BATCH_SIZE,ids.size())),
                "from",Timestamp.from(fromInclusive),"to",Timestamp.from(toExclusive));
            var products=named.query("SELECT "+COLUMNS+" FROM product WHERE store_id=:store AND product_id IN (:ids)",params,mapper);
            var batches=new HashMap<Integer,List<ExpiryRiskCalculator.Batch>>();
            named.query("""
                SELECT b.product_id,b.batch_id,b.push_day,b.expiry_date,b.remaining_quantity,b.status
                FROM inventory_batch b JOIN product p ON p.product_id=b.product_id
                WHERE p.store_id=:store AND b.product_id IN (:ids)
                ORDER BY b.product_id,b.batch_id
                """,params,(RowCallbackHandler)rs->batches.computeIfAbsent(rs.getInt(1),ignored->new ArrayList<>())
                    .add(new ExpiryRiskCalculator.Batch(rs.getInt(2),rs.getObject(3,LocalDate.class),rs.getObject(4,LocalDate.class),
                        rs.getLong(5),rs.getString(6))));
            var sales=new HashMap<Integer,Long>();
            named.query("""
                SELECT i.product_id,SUM(i.quantity)
                FROM sales_transaction t JOIN transaction_item i ON i.store_id=t.store_id AND i.transaction_id=t.transaction_id
                WHERE t.store_id=:store AND i.product_id IN (:ids) AND t.status='COMPLETED' AND t.f03_eligible=TRUE
                    AND t.occurred_at>=:from AND t.occurred_at<:to
                GROUP BY i.product_id
                """,params,(RowCallbackHandler)rs->sales.put(rs.getInt(1),rs.getLong(2)));
            for(var product:products) {
                int id=product.id();
                facts.put(id,new RiskFacts(product,batches.getOrDefault(id,List.of()),sales.getOrDefault(id,0L)));
            }
        }
        return facts;
    }
    public List<ExpiryScoreCalculator.Batch> batches(int storeId,int productId) {
        return jdbc.query("SELECT b.batch_id,b.expiry_date,b.remaining_quantity,b.status,b.received_at FROM inventory_batch b JOIN product p ON p.product_id=b.product_id WHERE p.store_id=? AND b.product_id=? ORDER BY b.expiry_date,b.received_at,b.batch_id",
            (rs,row)->new ExpiryScoreCalculator.Batch(rs.getInt(1),rs.getObject(2,LocalDate.class),rs.getLong(3),rs.getString(4),
                java.util.Objects.requireNonNull(rs.getObject(5,java.time.LocalDateTime.class),"inventory_batch.received_at is required")),storeId,productId);
    }
}
