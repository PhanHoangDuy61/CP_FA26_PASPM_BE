package vn.edu.fpt.paspm.catalog;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import vn.edu.fpt.paspm.common.ApiException;

@Component
public class CatalogLimits {
    public static final int MAX_ACTIVE_CATEGORIES = 30;
    public static final int MAX_NON_DELETED_PRODUCTS = 500;

    private final JdbcTemplate jdbc;

    public CatalogLimits(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void lockStore(int storeId) {
        if (jdbc.query("SELECT store_id FROM store WHERE store_id=? FOR UPDATE",
                (rs, row) -> rs.getInt(1), storeId).isEmpty()) {
            throw new ApiException(404, "Store not found");
        }
    }

    public void requireActiveCategorySlot(int storeId) {
        long current = jdbc.queryForObject(
                "SELECT COUNT(*) FROM category WHERE store_id=? AND status='ACTIVE'", Long.class, storeId);
        if (current >= MAX_ACTIVE_CATEGORIES) {
            throw new ApiException(409,
                    "Store has " + current + " ACTIVE categories; the limit is " + MAX_ACTIVE_CATEGORIES,
                    "CATEGORY_ACTIVE_LIMIT_EXCEEDED");
        }
    }

    public void requireProductSlot(int storeId) {
        long current = jdbc.queryForObject(
                "SELECT COUNT(*) FROM product WHERE store_id=? AND deleted_at IS NULL", Long.class, storeId);
        if (current >= MAX_NON_DELETED_PRODUCTS) {
            throw new ApiException(409,
                    "Store has " + current + " non-deleted products; the limit is " + MAX_NON_DELETED_PRODUCTS,
                    "PRODUCT_STORE_LIMIT_EXCEEDED");
        }
    }
}
