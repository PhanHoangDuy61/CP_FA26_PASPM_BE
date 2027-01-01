package vn.edu.fpt.paspm.storefront;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;
import vn.edu.fpt.paspm.catalog.store.StoreContracts.Industry;
import vn.edu.fpt.paspm.catalog.store.StoreImageUrls;
import vn.edu.fpt.paspm.utility.UtilitySettingsRepository;
import vn.edu.fpt.paspm.storefront.StorefrontContracts.PublicStore;
import vn.edu.fpt.paspm.storefront.StorefrontContracts.StoreSummary;
import vn.edu.fpt.paspm.storefront.StorefrontContracts.PromotionOffer;

@Repository
public class StorefrontRepository {
    private static final int ID_CHUNK_SIZE = 500;
    private final JdbcTemplate jdbc;

    private final UtilitySettingsRepository json;

    public StorefrontRepository(JdbcTemplate jdbc, UtilitySettingsRepository json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public record StoreRow(int id, String slug, String name, Industry industry, String iconKey, String bannerKey) {
        /** The public Store of the stores list and the cart; the image URLs come from the shared Store URL builder. */
        public PublicStore toPublic() {
            return new PublicStore(slug, name, industry, StoreImageUrls.publicUrl(id, iconKey), StoreImageUrls.publicUrl(id, bannerKey));
        }

        /** The Store of the home view. */
        public StoreSummary toSummary() {
            return new StoreSummary(slug, name, industry, StoreImageUrls.publicUrl(id, iconKey), StoreImageUrls.publicUrl(id, bannerKey));
        }
    }
    public record ProductRow(int id, String name, String description, String imageUrl, String unit,
            BigDecimal sellingPrice, Integer categoryId, String categoryName,
            boolean requiresExpiry, String status) {}
    public record AvailabilityRow(boolean productActive, long sellableQuantity, boolean missingRequiredExpiry) {}
    public record ProductResults(List<ProductRow> items, long totalElements) {}
    public record ActiveLayout(long campaignId, String campaignName, int snapshotId, long layoutId,
            long layoutVersion, String role, String status) {}
    public record PlacementRow(int productId, Long recommendationId, String recommendationType,
            Integer recommendationSnapshotId, String recommendationStatus, String recommendationPolicy,
            String zone, int blockNo, int position, String name, String description, String imageUrl,
            String unit, BigDecimal sellingPrice, Integer categoryId, String categoryName,
            boolean requiresExpiry, String productStatus) {}
    public record RecommendationRow(long id, int snapshotId, String type, String status, String policy,
            Integer anchorProductId) {}

    private static final String PRODUCT_SELECT = """
            SELECT p.product_id,p.name,p.description,p.image_url,p.unit,p.selling_price,
                   p.category_id,c.name AS category_name,p.requires_expiry,p.status
            FROM product p
            LEFT JOIN category c ON c.store_id=p.store_id AND c.category_id=p.category_id
            """;

    /** A Store is public exactly when it is ACTIVE (DEC-20261123-01); its F09 storeSlug is store.slug (V27). */
    public List<StoreRow> publicStores() {
        return jdbc.query("""
                SELECT store_id,slug,name,industry,icon_key,banner_key FROM store
                WHERE status='ACTIVE'
                ORDER BY name,slug
                """, (rs, row) -> storeRow(rs));
    }

    public StoreRow publicStore(String slug) {
        return publicStore(slug, false);
    }

    public StoreRow publicStoreForUpdate(String slug) {
        return publicStore(slug, true);
    }

    private StoreRow publicStore(String slug, boolean lock) {
        return jdbc.query("""
                SELECT store_id,slug,name,industry,icon_key,banner_key FROM store
                WHERE slug=? AND status='ACTIVE'
                """ + (lock ? " FOR UPDATE" : ""), (rs, row) -> storeRow(rs), slug).stream().findFirst().orElse(null);
    }

    private static StoreRow storeRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new StoreRow(rs.getInt("store_id"), rs.getString("slug"), rs.getString("name"),
                Industry.valueOf(rs.getString("industry")), rs.getString("icon_key"), rs.getString("banner_key"));
    }

    public boolean categoryExists(int storeId, int categoryId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM category WHERE store_id=? AND category_id=?",
                Integer.class, storeId, categoryId);
        return count != null && count == 1;
    }

    public ProductResults products(int storeId, String search, Integer categoryId,
            String sortColumn, String direction, int page, int pageSize) {
        StringBuilder where = new StringBuilder(" WHERE p.store_id=? AND p.status='ACTIVE' AND p.deleted_at IS NULL");
        List<Object> parameters = new ArrayList<>();
        parameters.add(storeId);
        if (!search.isBlank()) {
            where.append(" AND (LOWER(p.name) LIKE ? OR LOWER(COALESCE(p.description,'')) LIKE ?)");
            String pattern = "%" + search.trim().toLowerCase(java.util.Locale.ROOT) + "%";
            parameters.add(pattern);
            parameters.add(pattern);
        }
        if (categoryId != null) {
            where.append(" AND p.category_id=?");
            parameters.add(categoryId);
        }
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM product p" + where, Long.class, parameters.toArray());
        parameters.add(pageSize);
        parameters.add((long) page * pageSize);
        List<ProductRow> items = jdbc.query(PRODUCT_SELECT + where + " ORDER BY " + sortColumn + " "
                + direction + ",p.product_id ASC LIMIT ? OFFSET ?", productMapper(), parameters.toArray());
        return new ProductResults(items, count == null ? 0 : count);
    }

    public ProductRow activeProduct(int storeId, int productId) {
        return jdbc.query(PRODUCT_SELECT + " WHERE p.store_id=? AND p.product_id=? AND p.status='ACTIVE' AND p.deleted_at IS NULL",
                productMapper(), storeId, productId).stream().findFirst().orElse(null);
    }

    Integer newestReadySnapshot(int store) {
        return jdbc.query("""
                SELECT snapshot_id FROM utility_snapshot WHERE store_id=? AND status='READY'
                ORDER BY created_at DESC, snapshot_id DESC LIMIT 1
                """, (rs, n) -> rs.getInt(1), store).stream().findFirst().orElse(null);
    }

    public Map<Integer, BigDecimal> shelfTotals(int store, int snapshot) {
        boolean archived = jdbc.queryForObject("""
                SELECT COUNT(*) FROM utility_snapshot_storage
                WHERE store_id=? AND snapshot_id=? AND storage_kind='LEGACY_V5_ARCHIVE'
                """, Integer.class, store, snapshot) > 0;
        String table = archived ? "utility_matrix_item_legacy_v5" : "utility_matrix_item";
        var totals = new HashMap<Integer, BigDecimal>();
        jdbc.query("""
                SELECT m.product_id, SUM(m.weighted_utility)
                FROM %s m JOIN utility_snapshot s ON s.snapshot_id=m.snapshot_id
                WHERE s.store_id=? AND s.snapshot_id=? GROUP BY m.product_id
                """.formatted(table), (RowCallbackHandler) rs -> totals.put(rs.getInt(1), rs.getBigDecimal(2)), store, snapshot);
        return totals;
    }

    private static final String PUSH = """
                        p.requires_expiry=TRUE AND EXISTS
                        (SELECT 1 FROM inventory_batch b WHERE b.product_id=p.product_id
                         AND b.status='ACTIVE' AND b.remaining_quantity>0 AND b.push_day IS NOT NULL
                         AND b.push_day<=? AND b.expiry_date>=?)
                        """;

    private static final String SEASON = """
                        EXISTS (SELECT 1 FROM product_season ps JOIN season s
                         ON s.store_id=ps.store_id AND s.season_id=ps.season_id
                         WHERE ps.store_id=p.store_id AND ps.product_id=p.product_id
                         AND s.start_date<=? AND s.end_date>=?)
                        """;

    int publicProductCount(int store) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM product WHERE store_id=? AND status='ACTIVE' AND deleted_at IS NULL",
                Integer.class, store);
    }

    List<Integer> timelyProducts(int store, LocalDate today) {
        return jdbc.queryForList("SELECT p.product_id FROM product p WHERE p.store_id=? AND (("
                + PUSH + ") OR (" + SEASON + "))", Integer.class, store, today, today, today, today);
    }

    List<ProductRow> shelfProducts(int store, LocalDate coldDate) {
        String query = PRODUCT_SELECT + """
                WHERE p.store_id=? AND p.status='ACTIVE' AND p.deleted_at IS NULL AND c.status='ACTIVE'
                ORDER BY c.name,c.category_id,
                """;
        if (coldDate == null) return jdbc.query(query + "p.name,p.product_id", productMapper(), store);
        return jdbc.query(query + "CASE WHEN " + PUSH + " THEN 0 WHEN " + SEASON
                + " THEN 1 ELSE 2 END, CASE WHEN NOT (" + PUSH + ") AND NOT (" + SEASON
                + ") THEN p.product_id END DESC,p.name,p.product_id", productMapper(),
                store, coldDate, coldDate, coldDate, coldDate, coldDate, coldDate, coldDate, coldDate);
    }

    public List<ProductRow> activeProductsByCategory(int storeId) {
        return jdbc.query(PRODUCT_SELECT + """
                WHERE p.store_id=? AND p.status='ACTIVE' AND p.deleted_at IS NULL
                ORDER BY c.name IS NULL,c.name,c.category_id,p.name,p.product_id
                """, productMapper(), storeId);
    }

    public List<ProductRow> highlightProducts(int storeId, LocalDate today, String key) {
        String sellable = """
                EXISTS (SELECT 1 FROM inventory_batch b WHERE b.product_id=p.product_id
                    AND b.status='ACTIVE' AND b.remaining_quantity>0
                    AND (b.expiry_date IS NULL OR b.expiry_date>=?)
                    AND (p.requires_expiry=FALSE OR b.expiry_date IS NOT NULL))
                """;
        String extra;
        String order;
        List<Object> parameters = new ArrayList<>(List.of(storeId, today));
        switch (key) {
            case "PUSH_PRIORITY" -> {
                extra = " AND " + PUSH;
                order = """
                        (SELECT MIN(b.expiry_date) FROM inventory_batch b WHERE b.product_id=p.product_id
                         AND b.status='ACTIVE' AND b.remaining_quantity>0 AND b.push_day IS NOT NULL
                         AND b.push_day<=? AND b.expiry_date>=?),p.product_id
                        """;
                parameters.addAll(List.of(today, today, today, today));
            }
            case "SEASONAL" -> {
                extra = " AND " + SEASON;
                order = "p.product_id";
                parameters.addAll(List.of(today, today));
            }
            case "NEW_ARRIVALS" -> {
                extra = "";
                order = "p.product_id DESC";
            }
            default -> throw new IllegalArgumentException("Unknown highlight");
        }
        return jdbc.query(PRODUCT_SELECT + " WHERE p.store_id=? AND p.status='ACTIVE' AND p.deleted_at IS NULL AND "
                + sellable + extra + " ORDER BY " + order + " LIMIT 8", productMapper(), parameters.toArray());
    }

    public Map<Integer, AvailabilityRow> availability(int storeId, List<Integer> productIds, LocalDate today) {
        if (productIds.isEmpty()) return Map.of();
        var result = new HashMap<Integer, AvailabilityRow>();
        List<Integer> ids = new TreeSet<>(productIds).stream().toList();
        for (int start = 0; start < ids.size(); start += ID_CHUNK_SIZE) {
            List<Integer> chunk = ids.subList(start, Math.min(start + ID_CHUNK_SIZE, ids.size()));
            String placeholders = String.join(",", java.util.Collections.nCopies(chunk.size(), "?"));
            List<Object> args = new ArrayList<>();
            args.add(today);
            args.add(storeId);
            args.addAll(chunk);
            jdbc.query("""
                    SELECT p.product_id,CASE WHEN p.deleted_at IS NULL THEN p.status ELSE 'DELETED' END AS status,
                           p.requires_expiry,
                           COALESCE(SUM(CASE WHEN b.status='ACTIVE' AND b.remaining_quantity>0
                               AND (b.expiry_date IS NULL OR b.expiry_date>=?)
                               AND (p.requires_expiry=FALSE OR b.expiry_date IS NOT NULL)
                               THEN b.remaining_quantity ELSE 0 END),0) AS sellable_quantity,
                           CASE WHEN p.requires_expiry=TRUE THEN
                               MAX(CASE WHEN b.status='ACTIVE' AND b.remaining_quantity>0
                                        AND b.expiry_date IS NULL THEN 1 ELSE 0 END)
                               ELSE 0 END AS missing_required_expiry
                    FROM product p
                    LEFT JOIN inventory_batch b ON b.product_id=p.product_id
                    WHERE p.store_id=? AND p.product_id IN (
                    """ + placeholders + ") GROUP BY p.product_id,p.status,p.deleted_at,p.requires_expiry",
                    (org.springframework.jdbc.core.RowCallbackHandler) rs -> result.put(rs.getInt("product_id"), new AvailabilityRow(
                            "ACTIVE".equals(rs.getString("status")), rs.getLong("sellable_quantity"),
                            rs.getBoolean("missing_required_expiry"))), args.toArray());
        }
        return Map.copyOf(result);
    }

    public Map<Integer, PromotionOffer> activeProductPromotions(int storeId, List<Integer> productIds, Instant now) {
        if (productIds.isEmpty()) return Map.of();
        var result = new LinkedHashMap<Integer, PromotionOffer>();
        List<Integer> ids = new TreeSet<>(productIds).stream().toList();
        for (int start = 0; start < ids.size(); start += ID_CHUNK_SIZE) {
            List<Integer> chunk = ids.subList(start, Math.min(start + ID_CHUNK_SIZE, ids.size()));
            String placeholders = String.join(",", java.util.Collections.nCopies(chunk.size(), "?"));
            List<Object> args = new ArrayList<>();
            args.add(storeId);
            args.add(Timestamp.from(now));
            args.add(Timestamp.from(now));
            args.addAll(chunk);
            jdbc.query("""
                    SELECT p.product_id,p.reference_price,p.final_price,p.starts_at,p.ends_at
                    FROM campaign_promotion p
                    JOIN campaign c ON c.store_id=p.store_id AND c.campaign_id=p.campaign_id
                    WHERE p.store_id=? AND c.status='ACTIVE' AND p.promotion_type='PRODUCT'
                      AND p.layout_id=c.selected_layout_id
                      AND p.reference_price IS NOT NULL AND p.starts_at<=? AND p.ends_at>?
                      AND p.product_id IN (
                    """ + placeholders + ") ORDER BY p.product_id,p.promotion_id",
                    (RowCallbackHandler) rs -> result.putIfAbsent(rs.getInt("product_id"),
                            promotionOffer(rs)), args.toArray());
        }
        return Map.copyOf(result);
    }

    public PromotionOffer activeBundlePromotion(int storeId, long campaignId, long layoutId,
            int blockNo, Instant now) {
        return jdbc.query("""
                SELECT p.reference_price,p.final_price,p.starts_at,p.ends_at
                FROM campaign_promotion p
                JOIN campaign c ON c.store_id=p.store_id AND c.campaign_id=p.campaign_id
                WHERE p.store_id=? AND p.campaign_id=? AND p.layout_id=? AND p.block_no=?
                  AND p.promotion_type='BUNDLE' AND c.status='ACTIVE' AND p.layout_id=c.selected_layout_id
                  AND p.reference_price IS NOT NULL AND p.starts_at<=? AND p.ends_at>?
                ORDER BY p.promotion_id
                """, rs -> rs.next() ? promotionOffer(rs) : null,
                storeId, campaignId, layoutId, blockNo, Timestamp.from(now), Timestamp.from(now));
    }

    public Long activeBundlePromotionId(int storeId, long campaignId, long layoutId, int blockNo, Instant now) {
        return jdbc.query("""
                SELECT p.promotion_id
                FROM campaign_promotion p
                JOIN campaign c ON c.store_id=p.store_id AND c.campaign_id=p.campaign_id
                WHERE p.store_id=? AND p.campaign_id=? AND p.layout_id=? AND p.block_no=?
                  AND p.promotion_type='BUNDLE' AND c.status='ACTIVE' AND p.layout_id=c.selected_layout_id
                  AND p.reference_price IS NOT NULL AND p.starts_at<=? AND p.ends_at>?
                ORDER BY p.promotion_id LIMIT 1
                """, rs -> rs.next() ? rs.getLong(1) : null,
                storeId, campaignId, layoutId, blockNo, Timestamp.from(now), Timestamp.from(now));
    }

    private static PromotionOffer promotionOffer(java.sql.ResultSet rs) throws java.sql.SQLException {
        BigDecimal reference = rs.getBigDecimal("reference_price");
        BigDecimal finalPrice = rs.getBigDecimal("final_price");
        return new PromotionOffer(reference, reference.subtract(finalPrice).setScale(2, RoundingMode.HALF_UP),
                finalPrice, rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant());
    }

    public ActiveLayout activeLayout(int storeId) {
        List<ActiveLayout> layouts = jdbc.query("""
                SELECT c.campaign_id,c.name AS campaign_name,c.utility_snapshot_id,l.layout_id,l.version,l.role,l.status
                FROM campaign c
                LEFT JOIN storefront_layout l
                  ON l.store_id=c.store_id AND l.layout_id=c.selected_layout_id
                WHERE c.store_id=? AND c.status='ACTIVE'
                ORDER BY c.campaign_id
                """, (rs, row) -> new ActiveLayout(rs.getLong("campaign_id"), rs.getString("campaign_name"),
                        rs.getInt("utility_snapshot_id"), rs.getLong("layout_id"), rs.getLong("version"),
                        rs.getString("role"), rs.getString("status")), storeId);
        if (layouts.size() > 1) throw new IllegalStateException("Multiple active campaigns violate the Store invariant");
        if (layouts.isEmpty()) return null;
        ActiveLayout active = layouts.get(0);
        if (active.layoutId() <= 0) throw new IllegalStateException("Active campaign has no selected layout");
        return active;
    }

    public boolean hasLayoutRevision(int storeId, long layoutId, long version) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM storefront_layout_revision
                WHERE store_id=? AND layout_id=? AND version=?)
                """, Boolean.class, storeId, layoutId, version));
    }

    Integer placementPosition(int storeId, long layoutId, String zone, int blockNo, int productId) {
        return jdbc.query("""
                SELECT position FROM layout_placement
                WHERE store_id=? AND layout_id=? AND zone=? AND block_no=? AND product_id=?
                """, (rs, row) -> rs.getInt(1), storeId, layoutId, zone, blockNo, productId).stream().findFirst().orElse(null);
    }

    public List<PlacementRow> placements(int storeId, long layoutId) {
        return jdbc.query("""
                SELECT p.product_id,p.recommendation_id,r.type AS recommendation_type,
                       r.utility_snapshot_id AS recommendation_snapshot_id,r.review_status AS recommendation_status,
                       r.policy_snapshot AS recommendation_policy,p.zone,p.block_no,p.position,
                       pr.name,pr.description,pr.image_url,pr.unit,pr.selling_price,pr.category_id,
                       c.name AS category_name,pr.requires_expiry,
                       CASE WHEN pr.deleted_at IS NULL THEN pr.status ELSE 'DELETED' END AS product_status
                FROM layout_placement p
                JOIN product pr ON pr.store_id=p.store_id AND pr.product_id=p.product_id
                LEFT JOIN category c ON c.store_id=pr.store_id AND c.category_id=pr.category_id
                LEFT JOIN recommendation r ON r.store_id=p.store_id AND r.recommendation_id=p.recommendation_id
                WHERE p.store_id=? AND p.layout_id=? AND p.zone <> 'STOCK'
                ORDER BY p.zone,p.block_no,p.position,p.product_id
                """, (rs, row) -> {
            long recommendationId = rs.getLong("recommendation_id");
            Long nullableRecommendationId = rs.wasNull() ? null : recommendationId;
            int snapshot = rs.getInt("recommendation_snapshot_id");
            Integer nullableSnapshot = rs.wasNull() ? null : snapshot;
            return new PlacementRow(rs.getInt("product_id"), nullableRecommendationId,
                    rs.getString("recommendation_type"), nullableSnapshot, rs.getString("recommendation_status"),
                    rs.getString("recommendation_policy"), rs.getString("zone"), rs.getInt("block_no"),
                    rs.getInt("position"), rs.getString("name"), rs.getString("description"),
                    rs.getString("image_url"), rs.getString("unit"), rs.getBigDecimal("selling_price"),
                    (Integer) rs.getObject("category_id"), rs.getString("category_name"),
                    rs.getBoolean("requires_expiry"), rs.getString("product_status"));
        }, storeId, layoutId);
    }

    Map<Integer, List<Integer>> revisionBundles(int storeId, long layoutId, long version) {
        var revisions = jdbc.queryForList("""
                SELECT placements_json FROM storefront_layout_revision
                WHERE store_id=? AND layout_id=? AND version=?
                """, String.class, storeId, layoutId, version);
        if (revisions.isEmpty()) return Map.of();
        var blocks = new LinkedHashMap<Integer, List<Integer>>();
        for (JsonNode row : json.read(revisions.get(0), JsonNode.class)) {
            if ("BUNDLE".equals(row.path("zone").asText())) {
                int productId = row.path("productId").asInt();
                int blockNo = row.path("blockNo").asInt();
                if (productId > 0 && blockNo > 0) {
                    blocks.computeIfAbsent(blockNo, ignored -> new ArrayList<>()).add(productId);
                }
            }
        }
        return blocks;
    }

    List<RecommendationRow> approvedBundleCandidates(int storeId, int snapshotId, String canonicalKey) {
        return jdbc.query("""
                SELECT recommendation_id,utility_snapshot_id,type,review_status,policy_snapshot,anchor_product_id
                FROM recommendation
                WHERE store_id=? AND utility_snapshot_id=? AND type='BUNDLE'
                  AND review_status='APPROVED' AND canonical_key=?
                """, (rs, row) -> new RecommendationRow(rs.getLong("recommendation_id"),
                        rs.getInt("utility_snapshot_id"), rs.getString("type"), rs.getString("review_status"),
                        rs.getString("policy_snapshot"), rs.getObject("anchor_product_id", Integer.class)), storeId, snapshotId, canonicalKey);
    }

    public Map<Long, RecommendationRow> recommendations(int storeId, List<Long> recommendationIds) {
        if (recommendationIds.isEmpty()) return Map.of();
        String placeholders = String.join(",", java.util.Collections.nCopies(recommendationIds.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add(storeId);
        args.addAll(recommendationIds);
        var rows = jdbc.query("SELECT recommendation_id,utility_snapshot_id,type,review_status,policy_snapshot,anchor_product_id "
                + "FROM recommendation WHERE store_id=? AND recommendation_id IN (" + placeholders + ")",
                (rs, row) -> new RecommendationRow(rs.getLong("recommendation_id"),
                        rs.getInt("utility_snapshot_id"), rs.getString("type"), rs.getString("review_status"),
                        rs.getString("policy_snapshot"), rs.getObject("anchor_product_id", Integer.class)), args.toArray());
        var result = new HashMap<Long, RecommendationRow>();
        rows.forEach(row -> result.put(row.id(), row));
        return Map.copyOf(result);
    }

    public Map<Long, List<Integer>> recommendationProducts(int storeId, List<Long> recommendationIds) {
        if (recommendationIds.isEmpty()) return Map.of();
        String placeholders = String.join(",", java.util.Collections.nCopies(recommendationIds.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add(storeId);
        args.addAll(recommendationIds);
        Map<Long, List<Integer>> result = new LinkedHashMap<>();
        jdbc.query("SELECT recommendation_id,product_id FROM recommendation_item WHERE store_id=? "
                + "AND recommendation_id IN (" + placeholders + ") ORDER BY recommendation_id,product_id",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> result
                        .computeIfAbsent(rs.getLong("recommendation_id"), ignored -> new ArrayList<>())
                        .add(rs.getInt("product_id")), args.toArray());
        result.replaceAll((id, ids) -> List.copyOf(ids));
        return Map.copyOf(result);
    }

    private org.springframework.jdbc.core.RowMapper<ProductRow> productMapper() {
        return (rs, row) -> new ProductRow(rs.getInt("product_id"), rs.getString("name"),
                rs.getString("description"), rs.getString("image_url"), rs.getString("unit"),
                rs.getBigDecimal("selling_price"), (Integer) rs.getObject("category_id"),
                rs.getString("category_name"), rs.getBoolean("requires_expiry"), rs.getString("status"));
    }
}
