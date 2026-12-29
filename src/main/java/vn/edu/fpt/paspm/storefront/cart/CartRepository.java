package vn.edu.fpt.paspm.storefront.cart;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.ArrayList;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import vn.edu.fpt.paspm.storefront.cart.CartContracts.BundleComponentResult;
import vn.edu.fpt.paspm.storefront.StorefrontBundleService.Bundle;

@Repository
class CartRepository {
    private static final String LINES = """
            SELECT i.item_id,i.product_id,i.quantity,i.added_from_bundle,p.name,p.image_url,p.unit,p.selling_price
            FROM shopping_cart_item i
            LEFT JOIN product p ON p.store_id=i.store_id AND p.product_id=i.product_id
                AND p.status='ACTIVE' AND p.deleted_at IS NULL
            WHERE i.store_id=? AND i.cart_id=?
            """;

    record Cart(long id, long version, Instant updatedAt) {}
    record Line(long id, int productId, int quantity, boolean fromBundle, String name, String imageUrl,
            String unit, BigDecimal price) {}
    record BundleComponent(int productId, int requiredQuantity, int addedQuantity, boolean productActive) {}
    record BundleGroup(long id, long campaignId, long layoutId, long layoutVersion, int blockNo,
            boolean complete, BigDecimal activePrice, List<BundleComponent> components) {}
    private record BundleAllocation(long groupId, int addedQuantity) {}
    enum Event { ITEM_ADDED, ITEM_QUANTITY_CHANGED, ITEM_REMOVED, CART_CLEARED, BUNDLE_ADDED, BUNDLE_ADD_REJECTED }

    private final JdbcTemplate jdbc;

    CartRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // An existing row provides a common lock even before a Store cart has been created.
    void lockCustomer(int customerId) {
        jdbc.queryForObject("SELECT user_id FROM app_user WHERE user_id=? FOR UPDATE", Integer.class, customerId);
    }

    Cart find(int storeId, int customerId) {
        return jdbc.query("""
                SELECT cart_id,version,updated_at FROM shopping_cart WHERE store_id=? AND customer_user_id=?
                """, (rs, row) -> new Cart(rs.getLong(1), rs.getLong(2), rs.getTimestamp(3).toInstant()),
                storeId, customerId).stream().findFirst().orElse(null);
    }

    Cart create(int storeId, int customerId) {
        jdbc.update("INSERT INTO shopping_cart(store_id,customer_user_id) VALUES (?,?)", storeId, customerId);
        return find(storeId, customerId);
    }

    List<Line> lines(int storeId, long cartId) {
        return jdbc.query(LINES + " ORDER BY i.item_id", CartRepository::mapLine, storeId, cartId);
    }

    Line lineById(int storeId, long cartId, long itemId) {
        return jdbc.query(LINES + " AND i.item_id=?", CartRepository::mapLine, storeId, cartId, itemId)
                .stream().findFirst().orElse(null);
    }

    Line lineByProduct(int storeId, long cartId, int productId) {
        return jdbc.query(LINES + " AND i.product_id=?", CartRepository::mapLine, storeId, cartId, productId)
                .stream().findFirst().orElse(null);
    }

    private static Line mapLine(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Line(rs.getLong("item_id"), rs.getInt("product_id"), rs.getInt("quantity"),
                rs.getBoolean("added_from_bundle"), rs.getString("name"), rs.getString("image_url"),
                rs.getString("unit"), rs.getBigDecimal("selling_price"));
    }

    void insertLine(int storeId, long cartId, int productId, int quantity) {
        insertLine(storeId, cartId, productId, quantity, false);
    }

    void insertLine(int storeId, long cartId, int productId, int quantity, boolean fromBundle) {
        jdbc.update("""
                INSERT INTO shopping_cart_item(store_id,cart_id,product_id,quantity,added_from_bundle)
                VALUES (?,?,?,?,?)
                """, storeId, cartId, productId, quantity, fromBundle);
    }

    void updateQuantity(int storeId, long cartId, long itemId, int quantity) {
        jdbc.update("UPDATE shopping_cart_item SET quantity=? WHERE store_id=? AND cart_id=? AND item_id=?",
                quantity, storeId, cartId, itemId);
    }

    void addBundleToLine(int storeId, long cartId, long itemId, int quantity) {
        jdbc.update("""
                UPDATE shopping_cart_item SET quantity=?,added_from_bundle=TRUE
                WHERE store_id=? AND cart_id=? AND item_id=?
                """, quantity, storeId, cartId, itemId);
    }

    void deleteLine(int storeId, long cartId, long itemId) {
        jdbc.update("DELETE FROM shopping_cart_item WHERE store_id=? AND cart_id=? AND item_id=?",
                storeId, cartId, itemId);
    }

    int clear(int storeId, long cartId) {
        return jdbc.update("DELETE FROM shopping_cart_item WHERE store_id=? AND cart_id=?", storeId, cartId);
    }

    void advanceVersion(int storeId, long cartId) {
        jdbc.update("""
                UPDATE shopping_cart SET version=version+1,updated_at=CURRENT_TIMESTAMP(6)
                WHERE store_id=? AND cart_id=?
                """, storeId, cartId);
    }

    void recordChange(int storeId, long cartId, Event event) {
        advanceVersion(storeId, cartId);
        jdbc.update("INSERT INTO storefront_event(store_id,cart_id,event_type) VALUES (?,?,?)",
                storeId, cartId, event.name());
    }

    void recordBundle(int storeId, Long cartId, Bundle bundle, int addedUnits) {
        boolean rejected = addedUnits == 0;
        Event event = rejected ? Event.BUNDLE_ADD_REJECTED : Event.BUNDLE_ADDED;
        jdbc.update("""
                INSERT INTO storefront_event(store_id,cart_id,event_type,campaign_id,layout_id,layout_version,
                    block_no,bundle_origin,added_product_units,failure_code)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """, storeId, cartId, event.name(), bundle.campaignId(), bundle.layoutId(), bundle.layoutVersion(),
                bundle.blockNo(), bundle.origin().name(), addedUnits, rejected ? event.name() : null);
    }

    long insertBundleGroup(int storeId, long cartId, Bundle bundle, Long promotionId,
            List<BundleComponentResult> components) {
        boolean complete = components.stream().allMatch(item -> item.added() == item.requested());
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO shopping_cart_bundle_group(store_id,cart_id,campaign_id,layout_id,
                        layout_version,block_no,promotion_id,expected_component_count,complete)
                    VALUES (?,?,?,?,?,?,?,?,?)
                    """, new String[] {"bundle_group_id"});
            statement.setInt(1, storeId);
            statement.setLong(2, cartId);
            statement.setLong(3, bundle.campaignId());
            statement.setLong(4, bundle.layoutId());
            statement.setLong(5, bundle.layoutVersion());
            statement.setInt(6, bundle.blockNo());
            if (promotionId == null) statement.setNull(7, java.sql.Types.BIGINT);
            else statement.setLong(7, promotionId);
            statement.setInt(8, components.size());
            statement.setBoolean(9, complete);
            return statement;
        }, key);
        Number value = key.getKey();
        if (value == null) throw new IllegalStateException("Database did not return generated bundle group id");
        long groupId = value.longValue();
        var rows = new ArrayList<Object[]>();
        for (BundleComponentResult component : components) {
            rows.add(new Object[] {storeId, groupId, component.productId(),
                    component.requested(), component.added()});
        }
        jdbc.batchUpdate("""
                INSERT INTO shopping_cart_bundle_component(store_id,bundle_group_id,product_id,
                    required_quantity,added_quantity)
                VALUES (?,?,?,?,?)
                """, rows);
        return groupId;
    }

    List<BundleGroup> bundleGroups(int storeId, long cartId, Instant now) {
        List<BundleGroup> groups = jdbc.query("""
                SELECT g.bundle_group_id,g.campaign_id,g.layout_id,g.layout_version,g.block_no,g.complete,
                       p.final_price AS active_price
                FROM shopping_cart_bundle_group g
                LEFT JOIN campaign c ON c.store_id=g.store_id AND c.campaign_id=g.campaign_id
                    AND c.status='ACTIVE' AND c.selected_layout_id=g.layout_id
                LEFT JOIN campaign_promotion p ON p.store_id=g.store_id AND p.campaign_id=g.campaign_id
                    AND p.promotion_id=g.promotion_id AND p.reference_price IS NOT NULL
                    AND p.promotion_type='BUNDLE' AND p.layout_id=g.layout_id AND p.block_no=g.block_no
                    AND c.campaign_id IS NOT NULL
                    AND p.starts_at<=? AND p.ends_at>?
                WHERE g.store_id=? AND g.cart_id=?
                ORDER BY g.created_at,g.bundle_group_id
                """, (rs, row) -> new BundleGroup(rs.getLong("bundle_group_id"), rs.getLong("campaign_id"),
                        rs.getLong("layout_id"), rs.getLong("layout_version"), rs.getInt("block_no"),
                        rs.getBoolean("complete"), rs.getBigDecimal("active_price"), List.of()),
                java.sql.Timestamp.from(now), java.sql.Timestamp.from(now), storeId, cartId);
        var result = new ArrayList<BundleGroup>();
        for (BundleGroup group : groups) {
            List<BundleComponent> components = jdbc.query("""
                    SELECT c.product_id,c.required_quantity,c.added_quantity,
                           CASE WHEN p.status='ACTIVE' AND p.deleted_at IS NULL THEN TRUE ELSE FALSE END AS product_active
                    FROM shopping_cart_bundle_component c
                    LEFT JOIN product p ON p.store_id=c.store_id AND p.product_id=c.product_id
                    WHERE c.store_id=? AND c.bundle_group_id=?
                    ORDER BY c.product_id
                    """, (rs, row) -> new BundleComponent(rs.getInt("product_id"),
                            rs.getInt("required_quantity"), rs.getInt("added_quantity"),
                            rs.getBoolean("product_active")), storeId, group.id());
            result.add(new BundleGroup(group.id(), group.campaignId(), group.layoutId(), group.layoutVersion(),
                    group.blockNo(), group.complete(), group.activePrice(), List.copyOf(components)));
        }
        return List.copyOf(result);
    }

    void reconcileBundleComponents(int storeId, long cartId, int productId, int remainingLineQuantity) {
        List<BundleAllocation> allocations = jdbc.query("""
                SELECT c.bundle_group_id,c.added_quantity
                FROM shopping_cart_bundle_component c
                JOIN shopping_cart_bundle_group g
                  ON g.store_id=c.store_id AND g.bundle_group_id=c.bundle_group_id
                WHERE c.store_id=? AND g.cart_id=? AND c.product_id=? AND c.added_quantity>0
                ORDER BY g.created_at DESC,g.bundle_group_id DESC
                """, (rs, row) -> new BundleAllocation(rs.getLong("bundle_group_id"),
                        rs.getInt("added_quantity")), storeId, cartId, productId);
        int excess = allocations.stream().mapToInt(BundleAllocation::addedQuantity).sum()
                - remainingLineQuantity;
        for (BundleAllocation allocation : allocations) {
            if (excess <= 0) break;
            int revoked = Math.min(excess, allocation.addedQuantity());
            jdbc.update("""
                    UPDATE shopping_cart_bundle_component SET added_quantity=added_quantity-?
                    WHERE store_id=? AND bundle_group_id=? AND product_id=?
                    """, revoked, storeId, allocation.groupId(), productId);
            excess -= revoked;
        }
        refreshBundleCompleteness(storeId, cartId);
    }

    void deleteBundleGroups(int storeId, long cartId) {
        jdbc.update("""
                DELETE FROM shopping_cart_bundle_component
                WHERE store_id=? AND bundle_group_id IN (
                    SELECT bundle_group_id FROM shopping_cart_bundle_group WHERE store_id=? AND cart_id=?
                )
                """, storeId, storeId, cartId);
        jdbc.update("DELETE FROM shopping_cart_bundle_group WHERE store_id=? AND cart_id=?", storeId, cartId);
    }

    void clearBundleContributions(int storeId, long cartId) {
        jdbc.update("""
                UPDATE shopping_cart_bundle_component SET added_quantity=0
                WHERE store_id=? AND bundle_group_id IN (
                    SELECT bundle_group_id FROM shopping_cart_bundle_group WHERE store_id=? AND cart_id=?
                )
                """, storeId, storeId, cartId);
        refreshBundleCompleteness(storeId, cartId);
    }

    private void refreshBundleCompleteness(int storeId, long cartId) {
        List<Long> ids = jdbc.queryForList("""
                SELECT bundle_group_id FROM shopping_cart_bundle_group WHERE store_id=? AND cart_id=?
                """, Long.class, storeId, cartId);
        for (Long id : ids) {
            Integer expected = jdbc.queryForObject("""
                    SELECT expected_component_count FROM shopping_cart_bundle_group
                    WHERE store_id=? AND bundle_group_id=?
                    """, Integer.class, storeId, id);
            Integer actual = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM shopping_cart_bundle_component
                    WHERE store_id=? AND bundle_group_id=? AND required_quantity=added_quantity
                    """, Integer.class, storeId, id);
            jdbc.update("""
                    UPDATE shopping_cart_bundle_group SET complete=?
                    WHERE store_id=? AND bundle_group_id=?
                    """, actual != null && actual.equals(expected), storeId, id);
        }
    }
}
