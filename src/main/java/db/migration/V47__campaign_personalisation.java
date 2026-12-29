package db.migration;

import java.util.List;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public final class V47__campaign_personalisation extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        var connection = context.getConnection();
        boolean mysql = "MySQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName());
        try (var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE campaign ADD COLUMN personalisation_enabled BOOLEAN NOT NULL DEFAULT FALSE");
            statement.execute("ALTER TABLE campaign ADD COLUMN buy_again_enabled BOOLEAN NOT NULL DEFAULT FALSE");
            statement.execute("ALTER TABLE campaign ADD CONSTRAINT ck_campaign_buy_again CHECK (personalisation_enabled OR NOT buy_again_enabled)");
        }
        List<String> alterations = List.of(
                (mysql ? "DROP CHECK" : "DROP CONSTRAINT") + " ck_storefront_event_interaction_context",
                """
                ADD CONSTRAINT ck_storefront_event_interaction_context CHECK (
                    (event_type IN ('CLICK','ADD_TO_CART_CLICK')
                        AND interaction_id IS NOT NULL AND CHAR_LENGTH(interaction_id) = 36
                        AND campaign_id IS NOT NULL AND layout_id IS NOT NULL AND layout_version IS NOT NULL
                        AND block_no IS NOT NULL AND block_no > 0
                        AND block_type IS NOT NULL AND block_type IN ('BANNER','BUNDLE','CROSS_SELL','FBT')
                        AND (product_id IS NULL OR product_id > 0)
                        AND (placement_position IS NULL OR (product_id IS NOT NULL AND placement_position > 0)))
                    OR (event_type IN ('CLICK','ADD_TO_CART_CLICK')
                        AND interaction_id IS NOT NULL AND CHAR_LENGTH(interaction_id) = 36
                        AND campaign_id IS NOT NULL AND layout_id IS NOT NULL AND layout_version IS NOT NULL
                        AND block_type IS NOT NULL AND block_type IN ('FOR_YOU','BUY_AGAIN')
                        AND product_id IS NOT NULL AND product_id > 0 AND cart_id IS NULL
                        AND block_no IS NULL AND placement_position IS NULL AND bundle_origin IS NULL
                        AND added_product_units IS NULL AND failure_code IS NULL)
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
