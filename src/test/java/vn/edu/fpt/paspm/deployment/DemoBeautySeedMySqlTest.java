package vn.edu.fpt.paspm.deployment;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.TreeMap;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** The demo seed must need a confirmation and must never write into a Store that already exists. */
@EnabledIfSystemProperty(named = "paspm.test.mysql", matches = "true")
class DemoBeautySeedMySqlTest {
    private static final Path SEED = Path.of("scripts/seed/team_demo_beauty.sql");
    private static final List<String> TABLES = List.of("store", "product", "inventory_batch", "sales_transaction", "transaction_item");
    private MySqlTestDatabase database;

    @BeforeEach void migrate() throws Exception {
        database = MySqlTestDatabase.create();
        Flyway.configure().dataSource(database.url(), database.user(), database.password())
            .locations("classpath:db/migration").load().migrate();
        try (var connection = open(); var statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO store(name,slug,status) VALUES ('Existing Store','existing-store','ACTIVE')");
            statement.executeUpdate("INSERT INTO product(store_id,sku,name,name_key,unit,requires_expiry,selling_price,cost_price,status) "
                + "SELECT store_id,'SKU-EXIST000001','Tea','tea','box',TRUE,10,6,'ACTIVE' FROM store WHERE slug='existing-store'");
        }
    }

    @Test void refusesWithoutConfirmation() throws Exception {
        var before = contents();
        try (var connection = open()) {
            var error = assertThrows(SQLException.class, () -> run(connection, false));
            assertTrue(error.getMessage().contains("confirm_demo_seed"), error.getMessage());
        }
        assertEquals(before, contents());
        try (var connection = open()) { assertFalse(run(connection, true).isEmpty()); }
        assertEquals(before, contents());
    }

    @Test void aConfirmedRunAddsOneStoreAndUsesTheConfirmationUp() throws Exception {
        var before = contents();
        try (var connection = open()) {
            confirm(connection);
            assertEquals(List.of(), run(connection, true));
            var after = contents();
            try (var statement = connection.createStatement(); var rows = statement.executeQuery("""
                    SELECT COUNT(DISTINCT p.category_id), COUNT(DISTINCT ps.product_id), COUNT(DISTINCT b.product_id)
                    FROM store s JOIN product p USING(store_id)
                    JOIN season se ON se.store_id=s.store_id AND CURRENT_DATE BETWEEN se.start_date AND se.end_date
                    LEFT JOIN product_season ps ON ps.product_id=p.product_id AND ps.season_id=se.season_id
                    LEFT JOIN inventory_batch b ON b.product_id=p.product_id AND CURRENT_DATE BETWEEN b.push_day AND b.expiry_date
                    WHERE s.slug='team-demo-beauty' AND s.industry='COSMETICS'
                    """)) {
                assertTrue(rows.next());
                assertEquals(4, rows.getInt(1));
                assertTrue(rows.getInt(2) > 0);
                assertTrue(rows.getInt(3) > 0);
            }
            assertEquals(Map.of("store", 1, "product", 24, "inventory_batch", 24, "sales_transaction", 0, "transaction_item", 0), added(before, after));
            assertThrows(SQLException.class, () -> run(connection, false));
            assertEquals(after, contents());
        }
    }

    @Test void repeatedForcedRunsLeaveEveryRowUnchanged() throws Exception {
        try (var connection = open()) {
            confirm(connection);
            run(connection, false);
            var first = contents();
            for (int again = 0; again < 2; again++) {
                confirm(connection);
                assertFalse(run(connection, true).isEmpty());
                assertEquals(first, contents());
            }
        }
    }

    /** The mysql client sends a comment as a statement of its own, which resets ROW_COUNT(); JDBC does not show this. */
    @Test void nothingStandsBetweenTheStoreInsertAndItsRowCount() throws Exception {
        assertTrue(Files.readString(SEED).contains("WHERE @confirm_demo_seed = 'YES';\nSET @demo_store = IF(ROW_COUNT() = 1,"));
    }

    private Connection open() throws SQLException {
        return DriverManager.getConnection(database.url(), database.user(), database.password());
    }

    private static void confirm(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) { statement.execute("SET @confirm_demo_seed = 'YES'"); }
    }

    /** Runs the file like the mysql client; {@code force} goes on after an error, as {@code mysql --force} does. */
    private static List<String> run(Connection connection, boolean force) throws Exception {
        var errors = new java.util.ArrayList<String>();
        String script = Files.readString(SEED).replaceAll("(?m)^--.*$", "");
        try (var statement = connection.createStatement()) {
            for (String sql : script.split(";\\s*(\\n|$)")) {
                if (sql.isBlank()) continue;
                try { statement.execute(sql); }
                catch (SQLException e) {
                    if (!force) { statement.execute("ROLLBACK"); throw e; }
                    errors.add(e.getMessage());
                }
            }
        }
        return errors;
    }

    private Map<String, List<String>> contents() throws SQLException {
        var result = new TreeMap<String, List<String>>();
        try (var connection = open(); var statement = connection.createStatement()) {
            for (String table : TABLES) {
                var rows = new java.util.ArrayList<String>();
                try (var set = statement.executeQuery("SELECT * FROM " + table + " ORDER BY 1")) {
                    while (set.next()) {
                        var row = new StringBuilder();
                        for (int i = 1; i <= set.getMetaData().getColumnCount(); i++) row.append(set.getString(i)).append('|');
                        rows.add(row.toString());
                    }
                }
                result.put(table, rows);
            }
        }
        return result;
    }

    private static Map<String, Integer> added(Map<String, List<String>> before, Map<String, List<String>> after) {
        var result = new TreeMap<String, Integer>();
        for (String table : TABLES) {
            assertTrue(after.get(table).containsAll(before.get(table)), table);
            result.put(table, after.get(table).size() - before.get(table).size());
        }
        return result;
    }
}
