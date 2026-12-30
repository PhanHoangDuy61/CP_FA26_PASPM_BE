package vn.edu.fpt.paspm.storefront;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class StorefrontInteractionMigrationTest {
    private static final List<String> LEGACY_TYPES = List.of(
            "ITEM_ADDED", "ITEM_QUANTITY_CHANGED", "ITEM_REMOVED", "CART_CLEARED",
            "BUNDLE_ADDED", "BUNDLE_ADD_REJECTED");
    private static final String LEGACY_ROWS = """
            SELECT event_id, store_id, cart_id, event_type, occurred_at, campaign_id, layout_id,
                   layout_version, block_no, bundle_origin, added_product_units, failure_code
            FROM storefront_event ORDER BY event_id
            """;

    @Test
    void v41UpgradesV40WithoutRewritingExistingEvents() {
        verifyUpgrade(h2());
    }

    @Test
    void freshDatabaseEnforcesInteractionIdentityAndContext() {
        verifyFresh(h2());
    }

    static void verifyUpgrade(DataSource dataSource) {
        Flyway.configure().dataSource(dataSource).target("40").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        var context = createContext(jdbc, "legacy");
        jdbc.update("""
                INSERT INTO app_user(role_id,email,name,status)
                VALUES ((SELECT role_id FROM role WHERE code='END_CUSTOMER'),'buyer@example.test','Buyer','ACTIVE')
                """);
        int customer = jdbc.queryForObject("SELECT user_id FROM app_user WHERE email='buyer@example.test'", Integer.class);
        jdbc.update("INSERT INTO shopping_cart(store_id,customer_user_id) VALUES (?,?)", context.storeId(), customer);
        long cart = jdbc.queryForObject("SELECT cart_id FROM shopping_cart WHERE store_id=?", Long.class, context.storeId());
        for (String type : LEGACY_TYPES) {
            jdbc.update("""
                    INSERT INTO storefront_event(store_id,cart_id,event_type,campaign_id,layout_id,layout_version,
                                                 block_no,bundle_origin,added_product_units,failure_code)
                    VALUES (?,?,?,?,?,?,1,?,?,?)
                    """, context.storeId(), cart, type, context.campaignId(), context.layoutId(), 1,
                    "BUNDLE_ADDED".equals(type) ? "MINED" : null,
                    "BUNDLE_ADDED".equals(type) ? 4 : null,
                    "BUNDLE_ADD_REJECTED".equals(type) ? "BUNDLE_ADD_REJECTED" : null);
        }
        var before = jdbc.queryForList(LEGACY_ROWS);
        var priorMigrations = jdbc.queryForList("""
                SELECT installed_rank,version,checksum FROM flyway_schema_history WHERE success=TRUE ORDER BY installed_rank
                """);
        int priorRank = jdbc.queryForObject("SELECT MAX(installed_rank) FROM flyway_schema_history", Integer.class);

        var flyway = Flyway.configure().dataSource(dataSource).load();
        assertTrue(flyway.migrate().migrationsExecuted >= 1, "V41 must be pending after V40");
        flyway.validate();
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM flyway_schema_history WHERE version='41' AND success=TRUE
                """, Integer.class));
        assertEquals(priorMigrations, jdbc.queryForList("""
                SELECT installed_rank,version,checksum FROM flyway_schema_history
                WHERE success=TRUE AND installed_rank <= ? ORDER BY installed_rank
                """, priorRank));
        assertEquals(before, jdbc.queryForList(LEGACY_ROWS));
        assertEquals(LEGACY_TYPES.size(), jdbc.queryForObject("""
                SELECT COUNT(*) FROM storefront_event
                WHERE interaction_id IS NULL AND block_type IS NULL
                  AND product_id IS NULL AND placement_position IS NULL
                """, Integer.class));
        jdbc.update("INSERT INTO storefront_event(store_id,event_type) VALUES (?, 'ITEM_ADDED')", context.storeId());
        insertInteraction(jdbc, context, randomId(), "ADD_TO_CART_CLICK", "BUNDLE", null, null);
        assertEquals(4L, jdbc.queryForObject("""
                SELECT SUM(added_product_units) FROM storefront_event
                WHERE store_id=? AND event_type='BUNDLE_ADDED' AND bundle_origin='MINED'
                """, Long.class, context.storeId()));
        assertEquals(0, flyway.migrate().migrationsExecuted);
    }

    static void verifyFresh(DataSource dataSource) {
        Flyway.configure().dataSource(dataSource).load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        var first = createContext(jdbc, "first");
        var second = createContext(jdbc, "second");
        jdbc.update("""
                INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status)
                VALUES (?,'SKU-00000000001','Tracked Product','each',FALSE,10,2,'ACTIVE')
                """, first.storeId());
        int productId = jdbc.queryForObject("SELECT product_id FROM product WHERE store_id=?", Integer.class, first.storeId());
        String clickId = randomId();
        insertInteraction(jdbc, first, clickId, "CLICK", "CROSS_SELL", productId, 1);
        insertInteraction(jdbc, first, randomId(), "ADD_TO_CART_CLICK", "FBT", null, null);
        insertInteraction(jdbc, first, randomId(), "CLICK", "BANNER", productId, 1);
        insertInteraction(jdbc, first, randomId(), "CLICK", "BUNDLE", null, null);

        assertThrows(DuplicateKeyException.class,
                () -> insertInteraction(jdbc, second, clickId, "ADD_TO_CART_CLICK", "BUNDLE", null, null));
        assertInvalidContext(() -> insertInteraction(jdbc, first, null, "CLICK", "BANNER", null, null));
        assertInvalidContext(() -> insertInteraction(jdbc, first, randomId(), "CLICK", null, null, null));
        assertInvalidContext(() -> insertInteraction(jdbc, first, randomId(), "CLICK", "PROMOTION", null, null));
        assertInvalidContext(() -> insertInteraction(jdbc, first, randomId(), "ITEM_ADDED", "BANNER", null, null));
        assertInvalidContext(() -> insertInteraction(jdbc, first, randomId(), "CLICK", "BANNER", null, 1));
        assertInvalidContext(() -> insertInteraction(jdbc, first, randomId(), "CLICK", "BANNER", productId, 0));
        assertInvalidContext(() -> jdbc.update("""
                INSERT INTO storefront_event(store_id, event_type, interaction_id, block_type)
                VALUES (?, 'CLICK', ?, 'BANNER')
                """, first.storeId(), randomId()));
        assertThrows(DataIntegrityViolationException.class, () -> insertInteraction(jdbc,
                new Revision(first.storeId(), second.campaignId(), second.layoutId()), randomId(),
                "CLICK", "BANNER", null, null));
        assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM storefront_event", Integer.class));
        assertEquals("CLICK", jdbc.queryForObject(
                "SELECT event_type FROM storefront_event WHERE interaction_id=?", String.class, clickId));
    }

    private static void assertInvalidContext(Executable insert) {
        var failure = assertThrows(DataAccessException.class, insert);
        String detail = failure.getMostSpecificCause().getMessage().toLowerCase(Locale.ROOT);
        assertTrue(detail.contains("ck_storefront_event_interaction_context"), detail);
    }

    private static void insertInteraction(JdbcTemplate jdbc, Revision context, String interactionId,
            String eventType, String blockType, Integer productId, Integer position) {
        jdbc.update("""
                INSERT INTO storefront_event(store_id,event_type,campaign_id,layout_id,layout_version,block_no,
                                             interaction_id,block_type,product_id,placement_position)
                VALUES (?,?,?,?,?,1,?,?,?,?)
                """, context.storeId(), eventType, context.campaignId(), context.layoutId(), 1,
                interactionId, blockType, productId, position);
    }

    private static Revision createContext(JdbcTemplate jdbc, String slug) {
        jdbc.update("INSERT INTO store(name,slug) VALUES (?,?)", slug, slug);
        int store = jdbc.queryForObject("SELECT store_id FROM store WHERE slug=?", Integer.class, slug);
        String email = slug + "@example.test";
        jdbc.update("""
                INSERT INTO app_user(store_id,role_id,email,name,status)
                VALUES (?,(SELECT role_id FROM role WHERE code='MERCHANDISER'),?,?,'ACTIVE')
                """, store, email, slug);
        int actor = jdbc.queryForObject("SELECT user_id FROM app_user WHERE email=?", Integer.class, email);
        jdbc.update("""
                INSERT INTO campaign(store_id,name,created_by,campaign_source,priority_mode,priority_reference_date)
                VALUES (?,?,?,'OPERATIONAL','EXPIRY_ONLY',CURRENT_DATE)
                """, store, slug, actor);
        long campaign = jdbc.queryForObject("SELECT campaign_id FROM campaign WHERE store_id=?", Long.class, store);
        jdbc.update("""
                INSERT INTO storefront_layout(store_id,campaign_id,role,name,created_by) VALUES (?,?,'A',?,?)
                """, store, campaign, slug, actor);
        long layout = jdbc.queryForObject("SELECT layout_id FROM storefront_layout WHERE store_id=?", Long.class, store);
        jdbc.update("""
                INSERT INTO storefront_layout_revision(store_id,layout_id,version,placements_json,content_sha256,created_by)
                VALUES (?,?,1,'[]',?,?)
                """, store, layout, "a".repeat(64), actor);
        return new Revision(store, campaign, layout);
    }

    private static DataSource h2() {
        String url = "jdbc:h2:mem:phase4_" + randomId()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER";
        return new DriverManagerDataSource(url, "sa", "");
    }

    private static String randomId() {
        return UUID.randomUUID().toString();
    }

    private record Revision(int storeId, long campaignId, long layoutId) {}

    @Test void v47PreservesEventsAndSeparatesSuggestionClicks() { verifySuggestions(h2()); }

    static void verifySuggestions(DataSource source) {
        Flyway.configure().dataSource(source).target("46").load().migrate();
        var db = new JdbcTemplate(source);
        var ctx = createContext(db, "suggestions");
        insertInteraction(db, ctx, randomId(), "CLICK", "FBT", 11, 1);
        var before = db.queryForList("SELECT * FROM storefront_event");
        Flyway.configure().dataSource(source).load().migrate();
        assertEquals(before, db.queryForList("SELECT * FROM storefront_event"));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM campaign WHERE personalisation_enabled OR buy_again_enabled", Integer.class));
        for (String section : List.of("FOR_YOU", "BUY_AGAIN")) {
            String insert = """
                    INSERT INTO storefront_event(store_id,event_type,campaign_id,layout_id,layout_version,
                                                 interaction_id,block_type,product_id)
                    VALUES (?, 'CLICK', ?, ?, 1, ?, ?, ?)
                    """;
            db.update(insert, ctx.storeId(), ctx.campaignId(), ctx.layoutId(), randomId(), section, 11);
            assertInvalidContext(() -> db.update(insert, ctx.storeId(), ctx.campaignId(), ctx.layoutId(), randomId(), section, null));
            assertInvalidContext(() -> insertInteraction(db, ctx, randomId(), "CLICK", section, 11, 1));
        }
    }

    @Test void v48LeavesHistoricalPickupDetailsNull() { verifyPickup(h2()); }

    static void verifyPickup(DataSource source) {
        Flyway.configure().dataSource(source).target("47").load().migrate();
        var db = new JdbcTemplate(source);
        int store = createContext(db, "pickup").storeId();
        db.update("""
                INSERT INTO app_user(role_id,email,name,status)
                VALUES ((SELECT role_id FROM role WHERE code='END_CUSTOMER'),'old@example.test','Fixture','ACTIVE')
                """);
        int buyer = db.queryForObject("SELECT user_id FROM app_user WHERE email='old@example.test'", Integer.class);
        db.update("INSERT INTO shopping_cart(store_id,customer_user_id) VALUES (?,?)", store, buyer);
        db.update("""
                INSERT INTO checkout_quote(store_id,customer_user_id,cart_id,cart_version,subtotal,savings,total_amount,expires_at)
                SELECT store_id,customer_user_id,cart_id,1,10,0,10,CURRENT_TIMESTAMP FROM shopping_cart WHERE store_id=?
                """, store);
        db.update("""
                INSERT INTO customer_order(store_id,customer_user_id,quote_id,idempotency_key,subtotal,savings,total_amount,expires_at)
                SELECT store_id,customer_user_id,quote_id,'old-order',10,0,10,expires_at FROM checkout_quote WHERE store_id=?
                """, store);
        Flyway.configure().dataSource(source).load().migrate();
        assertEquals(1, db.queryForObject("""
                SELECT COUNT(*) FROM customer_order WHERE idempotency_key='old-order' AND total_amount=10
                AND contact_full_name IS NULL AND contact_phone IS NULL AND contact_email IS NULL AND contact_note IS NULL
                """, Integer.class));
    }
}
