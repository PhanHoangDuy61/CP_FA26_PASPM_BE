package vn.edu.fpt.paspm.layout;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Store-scoped priority ranking independent of F03 snapshots and mining. */
@Service
public class PrioritySectionRanking {
    /** V2 adds the stock list. The expiry and seasonal rankings are those of V1, whose saved evidence stays readable. */
    public static final String POLICY_VERSION = "PRIORITY_SECTIONS_V2";

    /** STOCK_ONLY is for suggestions: no layout section holds stock-priority products yet, so no campaign can use it. */
    public enum Mode { SEASONAL_ONLY, EXPIRY_ONLY, STOCK_ONLY, COMBINED }

    public record BatchEvidence(int batchId, LocalDate pushDay, LocalDate expiryDate, long remainingQuantity) {}

    public record SeasonEvidence(int seasonId, long version, String name, LocalDate startDate,
                                 LocalDate endDate, BigDecimal weight) {}

    public record ExpiryRank(int productId, String productName, int position, LocalDate earliestExpiry,
                             List<BatchEvidence> batches) {}

    public record SeasonalRank(int productId, String productName, int position, BigDecimal maxWeight,
                               List<SeasonEvidence> seasons) {}

    /** An active Product without required expiry, a saved stock priority above 0 and sellable stock (DEC-20261228-17). */
    public record StockRank(int productId, String productName, int position, BigDecimal stockPriority,
                            long sellableQuantity) {}

    public record Ranking(String policyVersion, LocalDate referenceDate, List<ExpiryRank> expiry,
                          List<SeasonalRank> seasonal, List<StockRank> stock) {}

    private static final String PRODUCT_SAFETY = """
            p.store_id=? AND p.status='ACTIVE' AND p.deleted_at IS NULL
            AND (p.requires_expiry=FALSE OR NOT EXISTS (
                SELECT 1 FROM inventory_batch missing
                WHERE missing.product_id=p.product_id AND missing.status='ACTIVE'
                    AND missing.remaining_quantity>0 AND missing.expiry_date IS NULL
            ))
            """;
    private final JdbcTemplate jdbc;

    public PrioritySectionRanking(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Ranking rank(int storeId, LocalDate referenceDate, Mode mode) {
        return switch (mode) {
            case EXPIRY_ONLY -> new Ranking(POLICY_VERSION, referenceDate, expiry(storeId, referenceDate), List.of(), List.of());
            case SEASONAL_ONLY -> new Ranking(POLICY_VERSION, referenceDate, List.of(), seasonal(storeId, referenceDate), List.of());
            case STOCK_ONLY -> new Ranking(POLICY_VERSION, referenceDate, List.of(), List.of(), stock(storeId, referenceDate));
            case COMBINED -> new Ranking(POLICY_VERSION, referenceDate, expiry(storeId, referenceDate),
                    seasonal(storeId, referenceDate), stock(storeId, referenceDate));
        };
    }

    private List<ExpiryRank> expiry(int storeId, LocalDate date) {
        var candidates = new LinkedHashMap<Integer, List<BatchEvidence>>();
        var names = new LinkedHashMap<Integer, String>();
        jdbc.query("""
                SELECT p.product_id,p.name,b.batch_id,b.push_day,b.expiry_date,b.remaining_quantity
                FROM product p JOIN inventory_batch b ON b.product_id=p.product_id
                WHERE
                """ + PRODUCT_SAFETY + """
                AND b.status='ACTIVE' AND b.remaining_quantity>0 AND b.push_day<=? AND b.expiry_date>=?
                ORDER BY b.expiry_date,p.product_id,b.batch_id
                """, rs -> {
            names.putIfAbsent(rs.getInt("product_id"), rs.getString("name"));
            candidates.computeIfAbsent(rs.getInt("product_id"), ignored -> new ArrayList<>())
                    .add(new BatchEvidence(rs.getInt("batch_id"), rs.getObject("push_day", LocalDate.class),
                            rs.getObject("expiry_date", LocalDate.class), rs.getLong("remaining_quantity")));
        }, storeId, date, date);
        List<ExpiryRank> ranked = new ArrayList<>();
        candidates.forEach((product, batches) -> ranked.add(
                new ExpiryRank(product, names.get(product), ranked.size() + 1, batches.get(0).expiryDate(), List.copyOf(batches))));
        return List.copyOf(ranked);
    }

    private List<SeasonalRank> seasonal(int storeId, LocalDate date) {
        var candidates = new LinkedHashMap<Integer, List<SeasonEvidence>>();
        var names = new LinkedHashMap<Integer, String>();
        jdbc.query("""
                SELECT p.product_id,p.name,s.season_id,s.version,s.name,s.start_date,s.end_date,s.weight
                FROM product p
                JOIN product_season ps ON ps.product_id=p.product_id AND ps.store_id=p.store_id
                JOIN season s ON s.season_id=ps.season_id AND s.store_id=ps.store_id
                WHERE
                """ + PRODUCT_SAFETY + """
                AND s.start_date<=? AND s.end_date>=?
                AND EXISTS (
                    SELECT 1 FROM inventory_batch b
                    WHERE b.product_id=p.product_id AND b.status='ACTIVE' AND b.remaining_quantity>0
                        AND (b.expiry_date IS NULL OR b.expiry_date>=?)
                )
                ORDER BY p.product_id,s.weight DESC,s.season_id
                """, rs -> {
            names.putIfAbsent(rs.getInt("product_id"), rs.getString("name"));
            candidates.computeIfAbsent(rs.getInt("product_id"), ignored -> new ArrayList<>())
                    .add(new SeasonEvidence(rs.getInt("season_id"), rs.getLong("version"), rs.getString("name"),
                            rs.getObject("start_date", LocalDate.class), rs.getObject("end_date", LocalDate.class),
                            rs.getBigDecimal("weight")));
        }, storeId, date, date, date);
        var order = Comparator.<Integer, BigDecimal>comparing(product -> candidates.get(product).get(0).weight())
                .reversed().thenComparingInt(Integer::intValue);
        List<SeasonalRank> ranked = new ArrayList<>();
        candidates.keySet().stream().sorted(order).forEach(product -> {
            List<SeasonEvidence> seasons = candidates.get(product);
            ranked.add(new SeasonalRank(product, names.get(product), ranked.size() + 1, seasons.get(0).weight(), List.copyOf(seasons)));
        });
        return List.copyOf(ranked);
    }

    private List<StockRank> stock(int storeId, LocalDate date) {
        return jdbc.query("""
                SELECT p.product_id,p.name,p.stock_priority,SUM(b.remaining_quantity) AS sellable
                FROM product p JOIN inventory_batch b ON b.product_id=p.product_id
                WHERE p.store_id=? AND p.status='ACTIVE' AND p.deleted_at IS NULL
                    AND p.requires_expiry=FALSE AND p.stock_priority>0
                    AND b.status='ACTIVE' AND b.remaining_quantity>0 AND (b.expiry_date IS NULL OR b.expiry_date>=?)
                GROUP BY p.product_id,p.name,p.stock_priority
                ORDER BY p.stock_priority DESC,p.product_id
                """, (rs, row) -> new StockRank(rs.getInt("product_id"), rs.getString("name"), row + 1,
                rs.getBigDecimal("stock_priority"), rs.getLong("sellable")), storeId, date);
    }
}
