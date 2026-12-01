package db.migration;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import vn.edu.fpt.paspm.catalog.product.ProductNameNormalizer;

/** Adds a per-Store unique normalized name key while keeping soft-deleted products out of the index. */
public class V37__f02_unique_product_name extends BaseJavaMigration {
    private record NameOwner(int storeId, int productId, String displayName) {}

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        Map<String, List<NameOwner>> owners = new HashMap<>();
        List<NameOwner> liveProducts = new ArrayList<>();

        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT store_id, product_id, name FROM product WHERE deleted_at IS NULL ORDER BY store_id, product_id")) {
            while (rows.next()) {
                var owner = new NameOwner(rows.getInt("store_id"), rows.getInt("product_id"), rows.getString("name"));
                liveProducts.add(owner);
                byte[] key = ProductNameNormalizer.key(owner.displayName());
                if (key.length > 1440) {
                    throw new FlywayException("F02 Product name key exceeds its supported size for product_id="
                            + owner.productId() + "; resolve the name before applying V37");
                }
                String storeKey = owner.storeId() + ":" + java.util.HexFormat.of().formatHex(key);
                owners.computeIfAbsent(storeKey, ignored -> new ArrayList<>()).add(owner);
            }
        }

        List<String> duplicates = owners.values().stream().filter(group -> group.size() > 1)
                .map(group -> "Store " + group.get(0).storeId() + " product IDs "
                        + group.stream().map(owner -> Integer.toString(owner.productId())).toList())
                .toList();
        if (!duplicates.isEmpty()) {
            throw new FlywayException("V37 cannot enforce unique Product names until existing normalized-name duplicates "
                    + "are resolved manually: " + String.join("; ", duplicates));
        }

        try (Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE product ADD COLUMN name_key VARBINARY(1440) NULL");
        }
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE product SET name_key=? WHERE store_id=? AND product_id=? AND deleted_at IS NULL")) {
            for (NameOwner owner : liveProducts) {
                update.setBytes(1, ProductNameNormalizer.key(owner.displayName()));
                update.setInt(2, owner.storeId());
                update.setInt(3, owner.productId());
                update.addBatch();
            }
            update.executeBatch();
        }
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE UNIQUE INDEX uq_product_store_name_key ON product(store_id, name_key)");
        }
    }
}
