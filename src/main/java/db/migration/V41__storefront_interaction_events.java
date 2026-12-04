package db.migration;

import java.util.List;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public final class V41__storefront_interaction_events extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        var connection = context.getConnection();
        boolean mysql = "MySQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName());
        List<String> alterations = List.of(
                "ADD COLUMN interaction_id VARCHAR(36) NULL",
                "ADD COLUMN block_type VARCHAR(16) NULL",
                "ADD COLUMN product_id INT NULL",
                "ADD COLUMN placement_position INT NULL",
                "ADD CONSTRAINT uq_storefront_event_interaction UNIQUE (interaction_id)",
                (mysql ? "DROP CHECK" : "DROP CONSTRAINT") + " ck_storefront_event_type",
                """
                ADD CONSTRAINT ck_storefront_event_type CHECK (event_type IN (
                    'ITEM_ADDED','ITEM_QUANTITY_CHANGED','ITEM_REMOVED','CART_CLEARED',
                    'BUNDLE_ADDED','BUNDLE_ADD_REJECTED','CLICK','ADD_TO_CART_CLICK'
                ))
                """,
                """
                ADD CONSTRAINT ck_storefront_event_interaction_context CHECK (
                    (event_type IN ('CLICK','ADD_TO_CART_CLICK')
                        AND interaction_id IS NOT NULL AND CHAR_LENGTH(interaction_id) = 36
                        AND campaign_id IS NOT NULL AND layout_id IS NOT NULL AND layout_version IS NOT NULL
                        AND block_no IS NOT NULL AND block_no > 0
                        AND block_type IS NOT NULL AND block_type IN ('BANNER','BUNDLE','CROSS_SELL','FBT')
                        AND (product_id IS NULL OR product_id > 0)
                        AND (placement_position IS NULL OR (product_id IS NOT NULL AND placement_position > 0)))
                    OR (event_type NOT IN ('CLICK','ADD_TO_CART_CLICK')
                        AND interaction_id IS NULL AND block_type IS NULL
                        AND product_id IS NULL AND placement_position IS NULL)
                )
                """);
        try (var statement = connection.createStatement()) {
            if (mysql) {
                // Keep the production table change atomic. H2 needs a separate ALTER for each clause.
                statement.execute("ALTER TABLE storefront_event " + String.join(", ", alterations));
            } else {
                for (String alteration : alterations) {
                    statement.execute("ALTER TABLE storefront_event " + alteration);
                }
            }
        }
    }
}
