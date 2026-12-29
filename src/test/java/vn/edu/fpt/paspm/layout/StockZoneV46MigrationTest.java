package vn.edu.fpt.paspm.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** V46 adds the STOCK section and the STOCK_ONLY mode without changing a saved layout, campaign or capacity value. */
class StockZoneV46MigrationTest {
    private static final String SAVED_POLICY = """
            {"totalPlacements":50,"sections":{"EXPIRY":{"maxBlocks":2,"maxPlacements":6},"SEASONAL":{"maxBlocks":1,"maxPlacements":3},\
            "BANNER":{"maxBlocks":5,"maxPlacements":5},"BUNDLE":{"maxBlocks":6,"maxPlacements":24},"CROSS_SELL":{"maxBlocks":3,"maxPlacements":12},\
            "FBT":{"maxBlocks":3,"maxPlacements":12},"PROMOTION":{"maxBlocks":6,"maxPlacements":24}}}""";
    private static final List<String> TABLES = List.of("store", "product", "campaign", "storefront_layout", "layout_placement");
    private final ObjectMapper json = new ObjectMapper();

    DataSource database() {
        return new DriverManagerDataSource("jdbc:h2:mem:v46-" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
    }

    @Test
    void upgradeKeepsSavedLimitsLayoutsAndCampaignsAndAddsTheDefaultForStock() throws Exception {
        DataSource source = database();
        Flyway.configure().dataSource(source).target("45").load().migrate();
        var jdbc = new JdbcTemplate(source);
        int product = seed(jdbc, "EXPIRY_ONLY");
        long layout = jdbc.queryForObject("SELECT MAX(layout_id) FROM storefront_layout", Long.class);
        place(jdbc, layout, product, "EXPIRY");
        jdbc.update("UPDATE system_configuration SET config_value=?,config_version=7 WHERE config_key='LAYOUT_CAPACITY_POLICY'", SAVED_POLICY);
        assertThrows(DataAccessException.class, () -> place(jdbc, layout, product, "STOCK"));
        var before = rows(jdbc);
        before.get("campaign").forEach(row -> {
            row.put("personalisation_enabled", false);
            row.put("buy_again_enabled", false);
        });
        var updated = jdbc.queryForMap("SELECT config_version,updated_by,updated_at FROM system_configuration WHERE config_key='LAYOUT_CAPACITY_POLICY'");

        var flyway = Flyway.configure().dataSource(source).load();
        flyway.migrate();
        flyway.validate();

        assertEquals(before, rows(jdbc));
        assertEquals(updated, jdbc.queryForMap("SELECT config_version,updated_by,updated_at FROM system_configuration WHERE config_key='LAYOUT_CAPACITY_POLICY'"));
        var expected = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(SAVED_POLICY);
        ((com.fasterxml.jackson.databind.node.ObjectNode) expected.get("sections")).set("STOCK", json.readTree("{\"maxBlocks\":1,\"maxPlacements\":8}"));
        assertEquals(expected, policy(jdbc));
        accepts(jdbc, layout, product);
        assertEquals(0, flyway.migrate().migrationsExecuted);
    }

    @Test
    void emptyDatabaseHasTheStockSectionAndMode() throws Exception {
        DataSource source = database();
        Flyway.configure().dataSource(source).load().migrate();
        var jdbc = new JdbcTemplate(source);
        assertEquals(json.readTree("{\"maxBlocks\":1,\"maxPlacements\":8}"), policy(jdbc).at("/sections/STOCK"));
        assertEquals(77, policy(jdbc).path("totalPlacements").asInt());
        int product = seed(jdbc, "STOCK_ONLY");
        accepts(jdbc, jdbc.queryForObject("SELECT MAX(layout_id) FROM storefront_layout", Long.class), product);
    }

    private void accepts(JdbcTemplate jdbc, long layout, int product) {
        place(jdbc, layout, product, "STOCK");
        assertThrows(DataAccessException.class, () -> place(jdbc, layout, product, "OVERSTOCK"));
        jdbc.update("UPDATE campaign SET priority_mode='STOCK_ONLY'");
        assertThrows(DataAccessException.class, () -> jdbc.update("UPDATE campaign SET priority_mode='OTHER_ONLY'"));
        assertThrows(DataAccessException.class, () -> jdbc.update("UPDATE campaign SET priority_mode=NULL"));
    }

    private int seed(JdbcTemplate jdbc, String mode) {
        jdbc.update("INSERT INTO store(name,slug) VALUES ('V46 store','v46-store')");
        int store = jdbc.queryForObject("SELECT MAX(store_id) FROM store", Integer.class);
        jdbc.update("INSERT INTO app_user(role_id,store_id,email,name,status) VALUES ((SELECT role_id FROM role WHERE code='MERCHANDISER'),?,'v46@example.test','V46','ACTIVE')", store);
        int actor = jdbc.queryForObject("SELECT MAX(user_id) FROM app_user", Integer.class);
        jdbc.update("INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status) VALUES (?,'SKU-00000000046','V46 product','each',FALSE,10,1,'ACTIVE')", store);
        int product = jdbc.queryForObject("SELECT MAX(product_id) FROM product", Integer.class);
        jdbc.update("INSERT INTO campaign(store_id,name,status,created_by,campaign_source,priority_mode,priority_reference_date) VALUES (?,'V46 campaign','DRAFT',?,'OPERATIONAL',?,CURRENT_DATE)", store, actor, mode);
        jdbc.update("INSERT INTO storefront_layout(store_id,campaign_id,role,status,name,created_by) VALUES (?,(SELECT MAX(campaign_id) FROM campaign),'A','DRAFT','A Priority',?)", store, actor);
        return product;
    }

    private static void place(JdbcTemplate jdbc, long layout, int product, String zone) {
        jdbc.update("INSERT INTO layout_placement(store_id,layout_id,product_id,zone,block_no,position) VALUES ((SELECT store_id FROM product WHERE product_id=?),?,?,?,1,1)",
                product, layout, product, zone);
    }

    private static Map<String, List<Map<String, Object>>> rows(JdbcTemplate jdbc) {
        var result = new LinkedHashMap<String, List<Map<String, Object>>>();
        for (String table : TABLES) result.put(table, jdbc.queryForList("SELECT * FROM " + table));
        return result;
    }

    private JsonNode policy(JdbcTemplate jdbc) throws Exception {
        JsonNode node = json.readTree(jdbc.queryForObject("SELECT config_value FROM system_configuration WHERE config_key='LAYOUT_CAPACITY_POLICY'", String.class));
        return node.isTextual() ? json.readTree(node.asText()) : node; // H2 keeps a bound string as a JSON string
    }
}
