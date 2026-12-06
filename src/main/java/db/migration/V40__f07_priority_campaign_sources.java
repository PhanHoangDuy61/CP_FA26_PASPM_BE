package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public final class V40__f07_priority_campaign_sources extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        var connection = context.getConnection();
        boolean mysql = "MySQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName());
        try (var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE campaign ADD COLUMN campaign_source VARCHAR(12) NULL");
            statement.execute("ALTER TABLE campaign ADD COLUMN priority_mode VARCHAR(20) NULL");
            statement.execute("ALTER TABLE campaign ADD COLUMN priority_reference_date DATE NULL");
            statement.execute("ALTER TABLE storefront_layout_revision ADD COLUMN priority_evidence JSON NULL");
            statement.execute("""
                    ALTER TABLE storefront_layout ADD CONSTRAINT fk_layout_campaign_scope
                    FOREIGN KEY(store_id,campaign_id) REFERENCES campaign(store_id,campaign_id)
                    """);
            for (String column : new String[] {"layout_a_id", "layout_b_id", "selected_layout_id"}) {
                statement.execute("ALTER TABLE campaign ADD CONSTRAINT fk_campaign_scope_" + column
                        + " FOREIGN KEY(store_id,campaign_id," + column + ")"
                        + " REFERENCES storefront_layout(store_id,campaign_id,layout_id)");
            }
            for (String table : new String[] {"campaign", "storefront_layout", "layout_placement"}) {
                statement.execute("ALTER TABLE " + table + (mysql
                        ? " MODIFY utility_snapshot_id INT NULL" : " ALTER COLUMN utility_snapshot_id DROP NOT NULL"));
            }
            statement.execute("ALTER TABLE layout_placement DROP "
                    + (mysql ? "CHECK" : "CONSTRAINT") + " ck_placement_zone");
            statement.execute("""
                    ALTER TABLE layout_placement ADD CONSTRAINT ck_placement_zone CHECK (
                        zone IN ('BASELINE','EXPIRY','SEASONAL','BANNER','BUNDLE','CROSS_SELL','FBT','PROMOTION'))
                    """);
            statement.execute("""
                    ALTER TABLE layout_placement ADD CONSTRAINT ck_placement_recommendation_snapshot
                    CHECK (recommendation_id IS NULL OR utility_snapshot_id IS NOT NULL)
                    """);
            statement.execute("""
                    ALTER TABLE campaign ADD CONSTRAINT ck_campaign_priority_source CHECK (
                        (campaign_source IS NULL AND utility_snapshot_id IS NOT NULL
                            AND priority_mode IS NULL AND priority_reference_date IS NULL)
                        OR (campaign_source IS NOT NULL
                            AND priority_mode IS NOT NULL AND priority_reference_date IS NOT NULL
                            AND priority_mode IN ('SEASONAL_ONLY','EXPIRY_ONLY','COMBINED')
                            AND ((campaign_source='OPERATIONAL' AND utility_snapshot_id IS NULL
                                  AND source_mining_run_id IS NULL AND layout_b_id IS NULL
                                  AND (decision IS NULL OR decision='KEEP_A') AND decision_report_id IS NULL)
                                 OR (campaign_source='ANALYSIS' AND utility_snapshot_id IS NOT NULL
                                     AND source_mining_run_id IS NOT NULL))))
                    """);
            statement.execute("""
                    ALTER TABLE storefront_layout ADD CONSTRAINT ck_layout_b_snapshot
                    CHECK (role <> 'B' OR utility_snapshot_id IS NOT NULL)
                    """);
        }
    }
}
