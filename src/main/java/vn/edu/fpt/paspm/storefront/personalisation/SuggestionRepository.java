package vn.edu.fpt.paspm.storefront.personalisation;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;
import vn.edu.fpt.paspm.utility.UtilitySettingsRepository;
import static vn.edu.fpt.paspm.storefront.personalisation.SuggestionRules.*;

@Repository
public class SuggestionRepository {
    private final JdbcTemplate jdbc;
    private final UtilitySettingsRepository json;

    public SuggestionRepository(JdbcTemplate jdbc, UtilitySettingsRepository json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public List<Integer> cart(int store, int customer) {
        return jdbc.queryForList("""
                SELECT i.product_id FROM shopping_cart c JOIN shopping_cart_item i
                  ON i.store_id=c.store_id AND i.cart_id=c.cart_id
                WHERE c.store_id=? AND c.customer_user_id=? ORDER BY i.item_id DESC
                """, Integer.class, store, customer);
    }

    public List<Purchase> purchases(int store, int customer, Instant now) {
        return jdbc.query("""
                SELECT i.product_id,COUNT(DISTINCT o.order_id)
                FROM customer_order o JOIN customer_order_item i ON i.store_id=o.store_id AND i.order_id=o.order_id
                WHERE o.store_id=? AND o.customer_user_id=? AND o.fulfillment_status='COMPLETED'
                  AND o.payment_status='PAID' AND o.completed_at BETWEEN ? AND ?
                  AND NOT EXISTS (SELECT 1 FROM manual_refund r WHERE r.store_id=o.store_id AND r.order_id=o.order_id)
                GROUP BY i.product_id ORDER BY MAX(o.completed_at) DESC,i.product_id
                """, (rs,n) -> new Purchase(rs.getInt(1),rs.getInt(2)), store, customer,
                Timestamp.from(now.minus(90, ChronoUnit.DAYS)), Timestamp.from(now));
    }

    public record Frozen(BigDecimal weight, int baskets) {}
    public Map<Integer,Frozen> frozen(int store, int snapshot) {
        if (snapshot == 0) return Map.of();
        boolean archive = jdbc.queryForObject("""
                SELECT COUNT(*) FROM utility_snapshot_storage
                WHERE store_id=? AND snapshot_id=? AND storage_kind='LEGACY_V5_ARCHIVE'
                """, Integer.class, store, snapshot) > 0;
        String table = archive ? "utility_matrix_item_legacy_v5" : "utility_matrix_item";
        var result = new HashMap<Integer,Frozen>();
        jdbc.query("""
                SELECT m.product_id,COALESCE(MAX(m.weight_value),1),COUNT(DISTINCT m.transaction_id)
                FROM %s m JOIN utility_snapshot s ON s.snapshot_id=m.snapshot_id
                WHERE s.store_id=? AND s.snapshot_id=? GROUP BY m.product_id
                """.formatted(table), (RowCallbackHandler) r -> result.put(r.getInt(1),
                new Frozen(r.getBigDecimal(2),r.getInt(3))), store,snapshot);
        return result;
    }

    /** F06 run ordering after removing the whole-group eligibility gate. Never depend on layout membership. */
    public List<Group> groups(int store, long campaign) {
        return groups(store, campaign, false);
    }

    public List<Group> groups(int store, long campaign, boolean unplacedOnly) {
        var result = new ArrayList<Group>();
        var members = new LinkedHashMap<Long,List<Integer>>();
        jdbc.query("""
                SELECT r.recommendation_id,r.anchor_product_id,a.label,a.metrics,i.product_id
                FROM campaign c
                JOIN recommendation r ON r.store_id=c.store_id AND r.utility_snapshot_id=c.utility_snapshot_id
                JOIN recommendation_item i ON i.store_id=r.store_id AND i.recommendation_id=r.recommendation_id
                LEFT JOIN recommendation_analysis a ON a.store_id=r.store_id AND a.recommendation_id=r.recommendation_id
                WHERE c.store_id=? AND c.campaign_id=? AND c.status='ACTIVE'
                  AND r.review_status='APPROVED' AND r.reviewed_at<=c.published_at
                  AND r.type IN ('BUNDLE','FBT','CROSS_SELL')
                  AND EXISTS (SELECT 1 FROM recommendation_source src WHERE src.store_id=c.store_id
                      AND src.run_id=c.source_mining_run_id AND src.recommendation_id=r.recommendation_id)
                  AND (?=FALSE OR NOT EXISTS (SELECT 1 FROM layout_placement lp
                      WHERE lp.store_id=c.store_id AND lp.layout_id=c.selected_layout_id
                        AND lp.recommendation_id=r.recommendation_id))
                ORDER BY r.utility DESC,r.support_count DESC,r.canonical_key,r.type,r.anchor_product_id,
                         r.recommendation_id,i.product_id
                """, (RowCallbackHandler) row -> {
            long id = row.getLong(1);
            var ids = members.get(id);
            if (ids == null) {
                ids = new ArrayList<>();
                members.put(id, ids);
                String metrics = row.getString(4);
                int support = metrics == null ? 0 : json.read(metrics,JsonNode.class).path("supportCount").asInt();
                result.add(new Group(ids, row.getInt(2), row.getString(3), support, result.size()));
            }
            ids.add(row.getInt(5));
        }, store, campaign, unplacedOnly);
        return result;
    }
}
