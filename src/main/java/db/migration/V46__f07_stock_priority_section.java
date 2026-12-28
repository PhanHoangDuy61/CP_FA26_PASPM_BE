package db.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** Adds the STOCK layout section and the STOCK_ONLY campaign mode. Saved capacity values stay; STOCK gets its default. */
public final class V46__f07_stock_priority_section extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        var connection = context.getConnection();
        String drop = "MySQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName()) ? "CHECK" : "CONSTRAINT";
        try (var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE layout_placement DROP " + drop + " ck_placement_zone");
            statement.execute("""
                    ALTER TABLE layout_placement ADD CONSTRAINT ck_placement_zone CHECK (
                        zone IN ('BASELINE','EXPIRY','SEASONAL','STOCK','BANNER','BUNDLE','CROSS_SELL','FBT','PROMOTION'))
                    """);
            statement.execute("ALTER TABLE campaign DROP " + drop + " ck_campaign_priority_source");
            statement.execute("""
                    ALTER TABLE campaign ADD CONSTRAINT ck_campaign_priority_source CHECK (
                        (campaign_source IS NULL AND utility_snapshot_id IS NOT NULL
                            AND priority_mode IS NULL AND priority_reference_date IS NULL)
                        OR (campaign_source IS NOT NULL
                            AND priority_mode IS NOT NULL AND priority_reference_date IS NOT NULL
                            AND priority_mode IN ('SEASONAL_ONLY','EXPIRY_ONLY','STOCK_ONLY','COMBINED')
                            AND ((campaign_source='OPERATIONAL' AND utility_snapshot_id IS NULL
                                  AND source_mining_run_id IS NULL AND layout_b_id IS NULL
                                  AND (decision IS NULL OR decision='KEEP_A') AND decision_report_id IS NULL)
                                 OR (campaign_source='ANALYSIS' AND utility_snapshot_id IS NOT NULL
                                     AND source_mining_run_id IS NOT NULL))))
                    """);
        }

        var json = new ObjectMapper();
        ObjectNode policy;
        try (var statement = connection.createStatement();
                var rows = statement.executeQuery("SELECT config_value FROM system_configuration WHERE config_key='LAYOUT_CAPACITY_POLICY'")) {
            if (!rows.next()) throw new IllegalStateException("LAYOUT_CAPACITY_POLICY is missing");
            var node = json.readTree(rows.getString(1));
            policy = (ObjectNode) (node.isTextual() ? json.readTree(node.asText()) : node); // H2 may hold a JSON string
        }
        var sections = (ObjectNode) policy.get("sections");
        if (sections.has("STOCK")) return;
        sections.putObject("STOCK").put("maxBlocks", 1).put("maxPlacements", 8);
        try (var update = connection.prepareStatement(
                "UPDATE system_configuration SET config_value=?,updated_at=updated_at WHERE config_key='LAYOUT_CAPACITY_POLICY'")) {
            update.setString(1, json.writeValueAsString(policy));
            update.executeUpdate();
        }
    }
}
