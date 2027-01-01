package vn.edu.fpt.paspm.layout;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import vn.edu.fpt.paspm.common.ApiException;
import static vn.edu.fpt.paspm.layout.PromotionContracts.*;

@Repository
class PromotionRepository {
    private final JdbcTemplate jdbc;

    PromotionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    record CampaignState(String status, Long selectedLayoutId, String campaignSource) {
        boolean layoutScoped() {
            return campaignSource != null;
        }
    }
    record ProductPrice(int productId, String name, BigDecimal sellingPrice, BigDecimal costPrice, String status, boolean deleted) {}
    record PromotionRow(long id, long campaignId, PromotionType type, Integer productId, long layoutId, int blockNo,
            PromotionDiscountType discountType, BigDecimal discountValue, BigDecimal referencePrice,
            BigDecimal referenceCost, BigDecimal finalPrice, Instant startsAt, Instant endsAt,
            boolean allowBelowCost, String belowCostReason, Integer approvedBy, Instant activatedAt, long version) {}

    void lockStore(int storeId) {
        if (jdbc.query("SELECT store_id FROM store WHERE store_id=? FOR UPDATE",
                (rs, row) -> rs.getInt(1), storeId).isEmpty()) {
            throw new ApiException(404, "Store not found");
        }
    }

    CampaignState campaign(int storeId, long campaignId, boolean lock) {
        var rows = jdbc.query("SELECT status,selected_layout_id,campaign_source FROM campaign WHERE store_id=? AND campaign_id=?"
                + (lock ? " FOR UPDATE" : ""), (rs, row) -> new CampaignState(rs.getString("status"),
                        nullableLong(rs, "selected_layout_id"), rs.getString("campaign_source")), storeId, campaignId);
        if (rows.isEmpty()) throw new ApiException(404, "Campaign not found");
        return rows.get(0);
    }

    List<PromotionRow> promotions(int storeId, long campaignId) {
        return jdbc.query("""
                SELECT * FROM campaign_promotion
                WHERE store_id=? AND campaign_id=?
                ORDER BY promotion_id
                """, PromotionRepository::promotion, storeId, campaignId);
    }

    List<PromotionRow> promotionsForLayout(int storeId, long campaignId, long layoutId) {
        return jdbc.query("""
                SELECT * FROM campaign_promotion
                WHERE store_id=? AND campaign_id=? AND layout_id=?
                ORDER BY promotion_id
                """, PromotionRepository::promotion, storeId, campaignId, layoutId);
    }

    PromotionRow promotion(int storeId, long campaignId, long promotionId, boolean lock) {
        var rows = jdbc.query("""
                SELECT * FROM campaign_promotion
                WHERE store_id=? AND campaign_id=? AND promotion_id=?
                """ + (lock ? " FOR UPDATE" : ""), PromotionRepository::promotion,
                storeId, campaignId, promotionId);
        if (rows.isEmpty()) throw new ApiException(404, "Campaign promotion not found");
        return rows.get(0);
    }

    String layoutRole(int storeId, long campaignId, long layoutId) {
        return jdbc.query("""
                SELECT role FROM storefront_layout
                WHERE store_id=? AND campaign_id=? AND layout_id=?
                """, rs -> rs.next() ? rs.getString("role") : null, storeId, campaignId, layoutId);
    }

    boolean ownsProduct(int storeId, int productId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM product WHERE store_id=? AND product_id=?)
                """, Boolean.class, storeId, productId));
    }

    List<ProductPrice> targetProducts(int storeId, long layoutId, PromotionType type, int blockNo, Integer productId) {
        String zone = type == PromotionType.PRODUCT ? "PROMOTION" : "BUNDLE";
        String productFilter = productId == null ? "" : " AND lp.product_id=?";
        Object[] args = productId == null
                ? new Object[] {storeId, layoutId, zone, blockNo}
                : new Object[] {storeId, layoutId, zone, blockNo, productId};
        return jdbc.query("""
                SELECT p.product_id,p.name,p.selling_price,p.cost_price,p.status,p.deleted_at
                FROM layout_placement lp
                JOIN product p ON p.store_id=lp.store_id AND p.product_id=lp.product_id
                WHERE lp.store_id=? AND lp.layout_id=? AND lp.zone=? AND lp.block_no=?
                """ + productFilter + " ORDER BY lp.position,lp.product_id",
                (rs, row) -> new ProductPrice(rs.getInt("product_id"), rs.getString("name"), rs.getBigDecimal("selling_price"),
                        rs.getBigDecimal("cost_price"), rs.getString("status"),
                        rs.getTimestamp("deleted_at") != null), args);
    }

    long insert(int storeId, long campaignId, CreatePromotionRequest request, int actorId) {
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO campaign_promotion(store_id,campaign_id,promotion_type,product_id,layout_id,
                        block_no,discount_type,discount_value,starts_at,ends_at,allow_below_cost,
                        below_cost_reason,created_by,updated_by)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, new String[] {"promotion_id"});
            statement.setInt(1, storeId);
            statement.setLong(2, campaignId);
            statement.setString(3, request.type().name());
            if (request.productId() == null) statement.setNull(4, java.sql.Types.INTEGER);
            else statement.setInt(4, request.productId());
            statement.setLong(5, request.layoutId());
            statement.setInt(6, request.blockNo());
            statement.setString(7, request.discountType().name());
            statement.setBigDecimal(8, request.discountValue());
            statement.setTimestamp(9, Timestamp.from(request.startsAt()));
            statement.setTimestamp(10, Timestamp.from(request.endsAt()));
            statement.setBoolean(11, request.allowBelowCost());
            statement.setString(12, request.belowCostReason());
            statement.setInt(13, actorId);
            statement.setInt(14, actorId);
            return statement;
        }, key);
        Number value = key.getKey();
        if (value == null) throw new IllegalStateException("Database did not return generated promotion id");
        return value.longValue();
    }

    void update(int storeId, long campaignId, long promotionId, UpdatePromotionRequest request, int actorId) {
        int rows = jdbc.update("""
                UPDATE campaign_promotion
                SET promotion_type=?,product_id=?,layout_id=?,block_no=?,discount_type=?,discount_value=?,
                    starts_at=?,ends_at=?,allow_below_cost=?,below_cost_reason=?,updated_by=?,
                    version=version+1,updated_at=CURRENT_TIMESTAMP(6)
                WHERE store_id=? AND campaign_id=? AND promotion_id=? AND version=?
                  AND reference_price IS NULL
                """, request.type().name(), request.productId(), request.layoutId(), request.blockNo(),
                request.discountType().name(), request.discountValue(), Timestamp.from(request.startsAt()),
                Timestamp.from(request.endsAt()), request.allowBelowCost(), request.belowCostReason(), actorId,
                storeId, campaignId, promotionId, request.expectedVersion());
        if (rows != 1) throw new ApiException(409, "Campaign promotion version or state changed");
    }

    void delete(int storeId, long campaignId, long promotionId) {
        int rows = jdbc.update("""
                DELETE FROM campaign_promotion
                WHERE store_id=? AND campaign_id=? AND promotion_id=? AND reference_price IS NULL
                """, storeId, campaignId, promotionId);
        if (rows != 1) throw new ApiException(409, "Activated promotion cannot be deleted");
    }

    List<PromotionRow> publishablePromotions(int storeId, long excludedCampaignId) {
        return jdbc.query("""
                SELECT p.* FROM campaign_promotion p
                JOIN campaign c ON c.store_id=p.store_id AND c.campaign_id=p.campaign_id
                WHERE p.store_id=? AND p.campaign_id<>? AND c.status IN ('PUBLISHED','ACTIVE')
                  AND p.layout_id=c.selected_layout_id
                ORDER BY p.promotion_id
                """, PromotionRepository::promotion, storeId, excludedCampaignId);
    }

    List<Integer> componentProductIds(int storeId, PromotionRow promotion) {
        return targetProducts(storeId, promotion.layoutId(), promotion.type(),
                promotion.blockNo(), promotion.productId()).stream().map(ProductPrice::productId).toList();
    }

    void freeze(int storeId, PromotionRow promotion, BigDecimal referencePrice, BigDecimal referenceCost,
            BigDecimal finalPrice, Instant activatedAt, Integer approvedBy) {
        jdbc.update("""
                UPDATE campaign_promotion
                SET reference_price=?,reference_cost=?,final_price=?,activated_at=?,approved_by=?,
                    version=version+1,updated_at=CURRENT_TIMESTAMP(6)
                WHERE store_id=? AND promotion_id=? AND reference_price IS NULL
                """, referencePrice, referenceCost, finalPrice, Timestamp.from(activatedAt), approvedBy,
                storeId, promotion.id());
    }

    Integer activeProductPromotionCount(int storeId, int productId, Instant now) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM campaign_promotion p
                JOIN campaign c ON c.store_id=p.store_id AND c.campaign_id=p.campaign_id
                WHERE p.store_id=? AND c.status='ACTIVE' AND p.layout_id=c.selected_layout_id
                  AND p.reference_price IS NOT NULL AND p.starts_at<=? AND p.ends_at>?
                  AND ((p.promotion_type='PRODUCT' AND p.product_id=?) OR
                       (p.promotion_type='BUNDLE' AND EXISTS (
                           SELECT 1 FROM layout_placement lp
                           WHERE lp.store_id=p.store_id AND lp.layout_id=p.layout_id
                             AND lp.zone='BUNDLE' AND lp.block_no=p.block_no AND lp.product_id=?)))
                """, Integer.class, storeId, Timestamp.from(now), Timestamp.from(now), productId, productId);
    }

    private static PromotionRow promotion(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        int productId = rs.getInt("product_id");
        Integer nullableProductId = rs.wasNull() ? null : productId;
        int approverId = rs.getInt("approved_by");
        Integer nullableApproverId = rs.wasNull() ? null : approverId;
        return new PromotionRow(rs.getLong("promotion_id"), rs.getLong("campaign_id"),
                PromotionType.valueOf(rs.getString("promotion_type")), nullableProductId,
                rs.getLong("layout_id"), rs.getInt("block_no"),
                PromotionDiscountType.valueOf(rs.getString("discount_type")), rs.getBigDecimal("discount_value"),
                rs.getBigDecimal("reference_price"), rs.getBigDecimal("reference_cost"), rs.getBigDecimal("final_price"),
                instant(rs.getTimestamp("starts_at")), instant(rs.getTimestamp("ends_at")),
                rs.getBoolean("allow_below_cost"), rs.getString("below_cost_reason"), nullableApproverId,
                instant(rs.getTimestamp("activated_at")), rs.getLong("version"));
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    private static Long nullableLong(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
