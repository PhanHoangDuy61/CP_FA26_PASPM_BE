package vn.edu.fpt.paspm.storefront;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.fpt.paspm.catalog.product.ProductRepository;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.layout.LayoutPolicyProperties;
import vn.edu.fpt.paspm.layout.LayoutRules;
import vn.edu.fpt.paspm.user.UserRepository;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:f09storefront;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.flyway.enabled=true",
        "paspm.jwt-secret=01234567890123456789012345678901",
        "paspm.otp-secret=test-only-otp-key-with-at-least-thirty-two-bytes",
        "paspm.bootstrap-email=", "paspm.bootstrap-password=",
        "paspm.store-time-zone=Asia/Ho_Chi_Minh",
        "paspm.layout.max-blocks-by-zone.BUNDLE=10",
        "paspm.layout.max-blocks-by-zone.CROSS_SELL=10",
        "paspm.layout.max-blocks-by-zone.FBT=10",
        "paspm.layout.max-blocks-by-zone.BANNER=10",
        "paspm.layout.max-products-by-zone.BUNDLE=30",
        "paspm.layout.max-products-by-zone.CROSS_SELL=30",
        "paspm.layout.max-products-by-zone.FBT=30",
        "paspm.layout.max-products-by-zone.BANNER=30"
})
@AutoConfigureMockMvc
class StorefrontIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired vn.edu.fpt.paspm.auth.AuthService auth;
    @Autowired ObjectMapper json;
    @Autowired StorefrontRepository storefronts;
    @Autowired InteractionKeys interactionKeys;
    @Autowired ProductRepository products;
    @MockitoSpyBean JdbcTemplate jdbcSpy;

    @Test
    void onlyOffersOnTheSelectedActiveLayoutAreEffective() throws Exception {
        int store = store("Alternative promotion test " + UUID.randomUUID(), true);
        int actor = user("MERCHANDISER", store);
        int shared = product(store, "Both alternatives", false, "ACTIVE", null, null);
        int alternativeOnly = product(store, "B only offer", false, "ACTIVE", null, null);
        batch(shared, 3, "ACTIVE", null);
        batch(alternativeOnly, 3, "ACTIVE", null);
        long layoutB = activeBundleLayout(store, snapshot(store, actor), actor, List.of(), List.of(), List.of());
        long campaign = jdbc.queryForObject("SELECT campaign_id FROM storefront_layout WHERE layout_id=?", Long.class, layoutB);
        long layoutA = jdbc.queryForObject("SELECT layout_a_id FROM campaign WHERE campaign_id=?", Long.class, campaign);
        jdbc.update("UPDATE campaign SET selected_layout_id=?,decision='KEEP_A' WHERE campaign_id=?", layoutA, campaign);

        Instant now = Instant.now();
        insertFrozenOffer(store, campaign, layoutB, "PRODUCT", shared, "9.00", actor, now);
        insertFrozenOffer(store, campaign, layoutB, "PRODUCT", alternativeOnly, "9.00", actor, now);
        insertFrozenOffer(store, campaign, layoutB, "BUNDLE", null, "9.00", actor, now);
        insertFrozenOffer(store, campaign, layoutA, "PRODUCT", shared, "8.00", actor, now);
        mvc.perform(get("/api/storefront/" + slug(store) + "/products/" + shared))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sellingPrice").value(10))
                .andExpect(jsonPath("$.promotion.promotionalPrice").value(8));
        assertFalse(storefronts.activeProductPromotions(store, List.of(alternativeOnly), now).containsKey(alternativeOnly));
        assertFalse(products.hasEffectivePromotion(store, alternativeOnly, now));
        assertTrue(products.hasEffectivePromotion(store, shared, now));
        assertNull(storefronts.activeBundlePromotion(store, campaign, layoutB, 1, now));
        assertNull(storefronts.activeBundlePromotionId(store, campaign, layoutB, 1, now));
    }

    private void insertFrozenOffer(int store, long campaign, long layout, String type, Integer product,
            String finalPrice, int actor, Instant now) {
        jdbc.update("""
                INSERT INTO campaign_promotion(store_id,campaign_id,promotion_type,product_id,layout_id,block_no,
                    discount_type,discount_value,reference_price,reference_cost,final_price,starts_at,ends_at,
                    activated_at,created_by,updated_by)
                VALUES (?,?,?,?,?,1,'PERCENT',10,10,2,?,?,?,CURRENT_TIMESTAMP,?,?)
                """, store, campaign, type, product, layout, new java.math.BigDecimal(finalPrice),
                java.sql.Timestamp.from(now.minusSeconds(60)), java.sql.Timestamp.from(now.plusSeconds(3600)),
                actor, actor);
    }

    @Test
    void coldStartHighlightsUseSellablePushDatesWithoutTransactions() throws Exception {
        int store = store("Cold " + UUID.randomUUID(), true);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        int eligible = product(store, "Eligible", true, "ACTIVE", null, null);
        batch(eligible, 4, "ACTIVE", today);
        jdbc.update("UPDATE inventory_batch SET push_day=? WHERE product_id=?", today, eligible);
        JsonNode home = json.readTree(mvc.perform(get("/api/storefront/" + slug(store) + "/home"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals("PUSH_PRIORITY", home.path("highlights").get(0).path("key").asText());
        assertEquals(eligible, home.path("highlights").get(0).path("products").get(0).path("productId").asInt());
        assertEquals("NEW_ARRIVALS", home.path("highlights").get(1).path("key").asText());
    }

    @Test
    void highlightDatesSeasonAndVisibilityBoundaries() throws Exception {
        int store = store("Boundaries " + UUID.randomUUID(), true);
        int actor = user("MERCHANDISER", store);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        int pushed = product(store, "Pushed", true, "ACTIVE", null, null);
        int future = product(store, "Tomorrow", true, "ACTIVE", null, null);
        int expired = product(store, "Expired", true, "ACTIVE", null, null);
        int missing = product(store, "Missing", true, "ACTIVE", null, null);
        int blocked = product(store, "Blocked", true, "ACTIVE", null, null);
        int inactive = product(store, "Inactive", true, "INACTIVE", null, null);
        int deleted = product(store, "Deleted", true, "ACTIVE", null, null);
        for (int id : List.of(pushed, future, missing, blocked, inactive, deleted)) batch(id, 3, id == blocked ? "BLOCKED" : "ACTIVE", today.plusDays(1));
        batch(expired, 3, "ACTIVE", today.minusDays(1));
        jdbc.update("UPDATE inventory_batch SET push_day=? WHERE product_id IN (?,?,?,?)", today, pushed, blocked, inactive, deleted);
        jdbc.update("UPDATE inventory_batch SET push_day=? WHERE product_id=?", today.plusDays(1), future);
        jdbc.update("UPDATE inventory_batch SET push_day=? WHERE product_id=?", today.minusDays(1), expired);
        jdbc.update("UPDATE product SET deleted_at=CURRENT_TIMESTAMP, deleted_by=?, status='INACTIVE' WHERE product_id=?", actor, deleted);
        jdbc.update("INSERT INTO season(store_id,name,start_date,end_date,weight,created_by,updated_by) VALUES (?,?,?,?,?,?,?)",
                store, "Active", today, today, 0.5, actor, actor);
        int season = jdbc.queryForObject("SELECT MAX(season_id) FROM season WHERE store_id=?", Integer.class, store);
        for (int id : List.of(pushed, blocked, inactive, deleted)) jdbc.update(
                "INSERT INTO product_season(store_id,season_id,product_id,assigned_by) VALUES (?,?,?,?)", store, season, id, actor);
        assertEquals(List.of(pushed), storefronts.highlightProducts(store, today, "PUSH_PRIORITY").stream().map(StorefrontRepository.ProductRow::id).toList());
        assertEquals(List.of(pushed), storefronts.highlightProducts(store, today, "SEASONAL").stream().map(StorefrontRepository.ProductRow::id).toList());
        assertTrue(storefronts.highlightProducts(store, today.minusDays(1), "SEASONAL").isEmpty());
        assertTrue(storefronts.highlightProducts(store, today.plusDays(1), "SEASONAL").isEmpty());
        assertFalse(storefronts.highlightProducts(store, today.minusDays(1), "PUSH_PRIORITY").stream().anyMatch(p -> p.id() == pushed));
        assertEquals(List.of(pushed), storefronts.highlightProducts(store, today.plusDays(1), "PUSH_PRIORITY").stream()
                .map(StorefrontRepository.ProductRow::id).filter(id -> id == pushed).toList());
        assertFalse(storefronts.highlightProducts(store, today.plusDays(2), "PUSH_PRIORITY").stream().anyMatch(p -> p.id() == pushed));
        assertEquals(List.of(missing, future, pushed), storefronts.highlightProducts(store, today, "NEW_ARRIVALS").stream()
                .map(StorefrontRepository.ProductRow::id).toList());
    }

    @Test
    void publicStoreAndCatalogRoutesAreAnonymousAndExposeOnlyPublicFields() throws Exception {
        mvc.perform(get("/api/storefront/active-layout")).andExpect(status().isUnauthorized());
        int store = store("Public " + UUID.randomUUID(), true);
        int active = product(store, "Public Milk", true, "ACTIVE", "Description", "https://images.example/milk.jpg");
        batch(active, 8, "ACTIVE", LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(3));
        product(store, "Alpha Product", false, "ACTIVE", null, null);
        product(store, "Zulu Product", false, "ACTIVE", null, null);
        int inactive = product(store, "Internal Draft", false, "INACTIVE", null, null);
        batch(inactive, 20, "ACTIVE", null);
        int foreignStore = store("Foreign " + UUID.randomUUID(), true);
        int foreignProduct = product(foreignStore, "Foreign Product", false, "ACTIVE", null, null);
        batch(foreignProduct, 3, "ACTIVE", null);

        JsonNode stores = json.readTree(mvc.perform(get("/api/storefront/stores"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        String slug = slug(store);
        JsonNode publicStore = findStore(stores, slug);
        assertNotNull(publicStore);
        // storeSlug, name, industry and the two nullable branding URLs (DEC-20261123-01); no internal id field.
        assertEquals(5, publicStore.size());
        assertEquals("FOOD_BEVERAGE", publicStore.path("industry").asText());
        assertTrue(publicStore.path("iconUrl").isNull(), "No icon uploaded: iconUrl is JSON null");
        assertTrue(publicStore.path("bannerUrl").isNull(), "No banner uploaded: bannerUrl is JSON null");
        assertFalse(publicStore.has("storeId"));
        assertFalse(publicStore.has("id"));

        mvc.perform(get("/api/storefront/" + slug + "/home"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.store.iconUrl").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.store.bannerUrl").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.fallbackType").value("DEFAULT_CATALOG"))
                .andExpect(jsonPath("$.zones").isEmpty())
                .andExpect(jsonPath("$.campaignName").doesNotExist());
        JsonNode fallbackProducts = json.readTree(mvc.perform(get("/api/storefront/" + slug + "/home"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .path("catalog").get(0).path("products");
        assertEquals(List.of("Alpha Product", "Public Milk", "Zulu Product"),
                java.util.stream.StreamSupport.stream(fallbackProducts.spliterator(), false)
                        .map(item -> item.path("name").asText()).toList());
        // FR-09.3 (PO review 2026-11-25): a product with no sellable stock is OUT_OF_STOCK, never another label.
        assertEquals(List.of("OUT_OF_STOCK", "AVAILABLE", "OUT_OF_STOCK"),
                java.util.stream.StreamSupport.stream(fallbackProducts.spliterator(), false)
                        .map(item -> item.path("availability").asText()).toList());

        JsonNode page = json.readTree(mvc.perform(get("/api/storefront/" + slug + "/products")
                .param("search", "Milk").param("page", "0").param("pageSize", "10"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andReturn().getResponse().getContentAsString());
        JsonNode product = page.path("items").get(0);
        assertEquals(active, product.path("productId").asInt());
        assertEquals("AVAILABLE", product.path("availability").asText());
        assertEquals("https://images.example/milk.jpg", product.path("imageUrl").asText());
        assertFalse(product.has("sku"));
        assertFalse(product.has("costPrice"));
        assertFalse(product.has("stockQuantity"));
        assertFalse(product.has("requiresExpiry"));

        JsonNode detail = json.readTree(mvc.perform(get("/api/storefront/" + slug + "/products/" + active))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals("Public Milk", detail.path("name").asText());
        assertFalse(detail.has("costPrice"));
        assertFalse(detail.has("stockQuantity"));
        assertFalse(detail.has("batch"));
        mvc.perform(get("/api/storefront/" + slug + "/products/" + inactive))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("Product not found"));
        mvc.perform(get("/api/storefront/" + slug + "/products/" + foreignProduct))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("Product not found"));
        mvc.perform(get("/api/storefront/unknown-store/home"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("Storefront not found"));
        mvc.perform(get("/api/storefront/no-such-store/home"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("Storefront not found"));
    }

    @Test
    void inactiveStoresAreNotPublicAndTheStoreSlugIsTheStoreManagementSlug() throws Exception {
        int store = store("Inactive " + UUID.randomUUID(), false);
        int product = product(store, "Hidden while inactive", false, "ACTIVE", null, null);
        batch(product, 5, "ACTIVE", null);
        String slug = slug(store);
        JsonNode publicStores = json.readTree(mvc.perform(get("/api/storefront/stores"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertNull(findStore(publicStores, slug));
        mvc.perform(get("/api/storefront/" + slug + "/home"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("Storefront not found"));
        mvc.perform(get("/api/storefront/" + slug + "/products"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("Storefront not found"));
        mvc.perform(get("/api/storefront/" + slug + "/products/" + product))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("Storefront not found"));

        // Reactivating the Store (DEC-20261123-01) is the only switch; the public slug is store.slug.
        jdbc.update("UPDATE store SET status='ACTIVE' WHERE store_id=?", store);
        publicStores = json.readTree(mvc.perform(get("/api/storefront/stores"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertNotNull(findStore(publicStores, slug));
        mvc.perform(get("/api/storefront/" + slug + "/products/" + product)).andExpect(status().isOk());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM campaign WHERE store_id=?", Integer.class, store));
    }

    @Test
    void softDeletedProductsAreHiddenEverywhereInThePublicStorefront() throws Exception {
        int store = store("Soft delete " + UUID.randomUUID(), true);
        int admin = user("STORE_ADMIN", store);
        int kept = product(store, "Kept product", false, "ACTIVE", null, null);
        int deleted = product(store, "Deleted product", false, "ACTIVE", null, null);
        int deletedButActive = product(store, "Deleted but still ACTIVE row", false, "ACTIVE", null, null);
        for (int id : List.of(kept, deleted, deletedButActive)) batch(id, 5, "ACTIVE", null);
        // DEC-20261124-03 soft delete sets INACTIVE + deleted_at; the second row checks the deleted_at guard alone.
        jdbc.update("UPDATE product SET status='INACTIVE',deleted_at=CURRENT_TIMESTAMP,deleted_by=? WHERE product_id=?",
                admin, deleted);
        jdbc.update("UPDATE product SET deleted_at=CURRENT_TIMESTAMP,deleted_by=? WHERE product_id=?",
                admin, deletedButActive);
        String slug = slug(store);

        JsonNode page = json.readTree(mvc.perform(get("/api/storefront/" + slug + "/products"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(1, page.path("totalElements").asInt());
        assertEquals(kept, page.path("items").get(0).path("productId").asInt());
        for (int id : List.of(deleted, deletedButActive)) {
            mvc.perform(get("/api/storefront/" + slug + "/products/" + id))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("Product not found"));
        }
        String home = mvc.perform(get("/api/storefront/" + slug + "/home"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(home.contains("Kept product"));
        assertFalse(home.contains("Deleted"));
        var availability = storefronts.availability(store, List.of(deletedButActive),
                LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")));
        assertFalse(availability.get(deletedButActive).productActive());
    }

    @Test
    void activeHomepageFailsClosedUntilEveryRecommendationZoneHasCaps() {
        ApiException error = assertThrows(ApiException.class,
                () -> new LayoutRules(new LayoutPolicyProperties()).requireConfiguredPublicCapacities());
        assertEquals(503, error.status());
        assertEquals("Storefront layout capacities are not configured", error.getMessage());
    }

    @Test
    void availabilityUsesSellableActiveBatchesAndOneBulkQuery() {
        int store = store("Availability " + UUID.randomUUID(), true);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        int validExpiry = product(store, "Valid expiry", true, "ACTIVE", null, null);
        int expiresToday = product(store, "Expires today", true, "ACTIVE", null, null);
        int expired = product(store, "Expired", true, "ACTIVE", null, null);
        int missingExpiry = product(store, "Missing expiry", true, "ACTIVE", null, null);
        int nonExpiring = product(store, "Non-expiring", false, "ACTIVE", null, null);
        int noStock = product(store, "No stock", false, "ACTIVE", null, null);
        int blocked = product(store, "Blocked", false, "ACTIVE", null, null);
        int inactive = product(store, "Inactive", false, "INACTIVE", null, null);
        batch(validExpiry, 5, "ACTIVE", today.plusDays(1));
        batch(expiresToday, 5, "ACTIVE", today);
        batch(expired, 5, "ACTIVE", today.minusDays(1));
        batch(missingExpiry, 5, "ACTIVE", null);
        batch(nonExpiring, 5, "ACTIVE", null);
        batch(blocked, 5, "BLOCKED", today.plusDays(1));
        batch(inactive, 5, "ACTIVE", null);

        clearInvocations(jdbcSpy);
        var result = storefronts.availability(store,
                List.of(validExpiry, expiresToday, expired, missingExpiry, nonExpiring, noStock, blocked, inactive), today);
        assertTrue(result.get(validExpiry).sellableQuantity() > 0);
        // DEC-20261124-01: a batch is still sellable on its expiry date and expired only the day after.
        assertTrue(result.get(expiresToday).sellableQuantity() > 0);
        assertEquals(0, result.get(expired).sellableQuantity());
        assertEquals(0, result.get(missingExpiry).sellableQuantity());
        assertTrue(result.get(missingExpiry).missingRequiredExpiry());
        assertTrue(result.get(nonExpiring).sellableQuantity() > 0);
        assertEquals(0, result.get(noStock).sellableQuantity());
        assertEquals(0, result.get(blocked).sellableQuantity());
        assertFalse(result.get(inactive).productActive());
        verify(jdbcSpy, times(1)).query(contains("missing_required_expiry"),
                any(RowCallbackHandler.class), any(Object[].class));
    }

    @Test
    void activeLayoutBExposesAllBundleActionsAndKeepsOtherZonesFiltered() throws Exception {
        int store = store("Campaign " + UUID.randomUUID(), true);
        int actor = user("MERCHANDISER", store);
        int snapshot = snapshot(store, actor);
        List<Integer> valid = List.of(
                product(store, "Valid bundle A", false, "ACTIVE", "A", null),
                product(store, "Valid bundle B", false, "ACTIVE", "B", null));
        valid.forEach(id -> batch(id, 4, "ACTIVE", null));
        List<Integer> pending = List.of(
                product(store, "Pending bundle A", false, "ACTIVE", null, null),
                product(store, "Pending bundle B", false, "ACTIVE", null, null));
        pending.forEach(id -> batch(id, 4, "ACTIVE", null));
        List<Integer> expired = List.of(
                product(store, "Expired bundle A", true, "ACTIVE", null, null),
                product(store, "Expired bundle B", true, "ACTIVE", null, null));
        expired.forEach(id -> batch(id, 4, "ACTIVE",
                LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).minusDays(1)));
        List<Integer> crossSell = List.of(
                product(store, "Cross-sell A", false, "ACTIVE", null, null),
                product(store, "Cross-sell B", false, "ACTIVE", null, null));
        crossSell.forEach(id -> batch(id, 4, "ACTIVE", null));
        List<Integer> validFbt = List.of(
                product(store, "Valid FBT A", false, "ACTIVE", null, null),
                product(store, "Valid FBT B", false, "ACTIVE", null, null));
        validFbt.forEach(id -> batch(id, 4, "ACTIVE", null));
        List<Integer> banner = List.of(product(store, "Banner", false, "ACTIVE", null, null));
        batch(banner.get(0), 4, "ACTIVE", null);
        long validRec = recommendation(store, snapshot, actor, "BUNDLE", valid, true);
        long pendingRec = recommendation(store, snapshot, actor, "BUNDLE", pending, false);
        long expiredRec = recommendation(store, snapshot, actor, "FBT", expired, true);
        long crossSellRec = recommendation(store, snapshot, actor, "CROSS_SELL", crossSell, true);
        long fbtRec = recommendation(store, snapshot, actor, "FBT", validFbt, true);
        long bannerRec = recommendation(store, snapshot, actor, "BANNER", banner, true);
        long layout = activeBundleLayout(store, snapshot, actor,
                List.of("BUNDLE", "BUNDLE", "FBT", "CROSS_SELL", "FBT", "BANNER"),
                List.of(validRec, pendingRec, expiredRec, crossSellRec, fbtRec, bannerRec),
                List.of(valid, pending, expired, crossSell, validFbt, banner));

        jdbc.update("INSERT INTO campaign(store_id,utility_snapshot_id,name,created_by,status) "
                + "VALUES (?,?,?,?,'DRAFT')", store, snapshot, "Never active", actor);
        jdbc.update("INSERT INTO campaign(store_id,utility_snapshot_id,name,created_by,status) "
                + "VALUES (?,?,?,?,'ENDED')", store, snapshot, "Already ended", actor);

        JsonNode home = json.readTree(mvc.perform(get("/api/storefront/" + slug(store) + "/home"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertTrue(home.path("fallbackType").isNull());
        assertTrue(home.path("highlights").isEmpty());
        assertEquals("Chosen campaign", home.path("campaignName").asText());
        var renderedTypes = new java.util.HashSet<String>();
        home.path("zones").forEach(zone -> zone.path("placements")
                .forEach(placement -> renderedTypes.add(placement.path("type").asText())));
        assertEquals(java.util.Set.of("BUNDLE", "CROSS_SELL", "FBT", "BANNER"), renderedTypes);
        assertEquals(4, home.path("zones").size());
        assertEquals(2, home.path("zones").get(1).path("placements").get(0).path("products").size());
        JsonNode bundles = home.path("zones").get(1).path("placements");
        assertEquals(2, bundles.size());
        assertTrue(bundles.get(0).path("bundleKey").isTextual());
        assertTrue(bundles.get(1).path("bundleKey").isTextual());
        assertNotEquals(bundles.get(0).path("bundleKey").asText(), bundles.get(1).path("bundleKey").asText());
        home.path("zones").forEach(zone -> {
            if (!"BUNDLE".equals(zone.path("name").asText())) {
                zone.path("placements").forEach(placement -> assertFalse(placement.has("bundleKey")));
            }
        });
        String response = home.toString();
        for (String forbidden : List.of("recommendationId", "reviewStatus", "reviewHistory", "evidence",
                "priorityCoverage", "utility", "weightedUtility", "costPrice", "stockQuantity",
                "remainingQuantity", "batchCode", "expiryDate")) {
            assertFalse(response.contains(forbidden), "public projection must not contain " + forbidden);
        }
        assertTrue(layout > 0);
    }

    @Test
    void crossSellBlocksExposeTheSharedAnchorOfTheirSourceRecommendationsOnly() throws Exception {
        int store = store("Anchor " + UUID.randomUUID(), true);
        int actor = user("MERCHANDISER", store);
        int snapshot = snapshot(store, actor);
        List<Integer> ids = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) {
            int id = product(store, "Anchor product " + i, false, "ACTIVE", null, null);
            batch(id, 4, "ACTIVE", null);
            ids.add(id);
        }
        // CROSS_SELL anchors are the first product of each recommendation (see recommendation()).
        long anchored = recommendation(store, snapshot, actor, "CROSS_SELL", List.of(ids.get(0), ids.get(1)), true);
        long sameAnchorOther = recommendation(store, snapshot, actor, "CROSS_SELL", List.of(ids.get(0), ids.get(2)), true);
        long otherAnchorA = recommendation(store, snapshot, actor, "CROSS_SELL", List.of(ids.get(3), ids.get(4)), true);
        long otherAnchorB = recommendation(store, snapshot, actor, "CROSS_SELL", List.of(ids.get(5), ids.get(6)), true);
        long mixedManual = recommendation(store, snapshot, actor, "CROSS_SELL", List.of(ids.get(7)), true);
        long bundle = recommendation(store, snapshot, actor, "BUNDLE", List.of(ids.get(9), ids.get(10)), true);
        long fbt = recommendation(store, snapshot, actor, "FBT", List.of(ids.get(11)), true);
        long layout = activeBundleLayout(store, snapshot, actor, List.of("BUNDLE", "FBT"),
                List.of(bundle, fbt), List.of(List.of(ids.get(9), ids.get(10)), List.of(ids.get(11))));
        // Block 1: one source recommendation (shown products 0, 1). Block 2: two recommendations sharing anchor 0
        // (product 2 only, since product 0 is already placed). Block 3: different anchors. Block 4: manual only.
        // Block 5: a sourced product plus a manual product.
        placement(store, layout, snapshot, anchored, ids.get(0), "CROSS_SELL", 1, 1);
        placement(store, layout, snapshot, anchored, ids.get(1), "CROSS_SELL", 1, 2);
        placement(store, layout, snapshot, sameAnchorOther, ids.get(2), "CROSS_SELL", 2, 3);
        placement(store, layout, snapshot, otherAnchorA, ids.get(3), "CROSS_SELL", 3, 4);
        placement(store, layout, snapshot, otherAnchorB, ids.get(5), "CROSS_SELL", 3, 5);
        placement(store, layout, snapshot, null, ids.get(4), "CROSS_SELL", 4, 6);
        placement(store, layout, snapshot, mixedManual, ids.get(7), "CROSS_SELL", 5, 7);
        placement(store, layout, snapshot, null, ids.get(8), "CROSS_SELL", 5, 8);

        JsonNode home = json.readTree(mvc.perform(get("/api/storefront/" + slug(store) + "/home"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        var anchors = new java.util.LinkedHashMap<String, JsonNode>();
        home.path("zones").forEach(zone -> zone.path("placements").forEach(placement -> {
            assertTrue(placement.has("anchorProductId"), "anchorProductId is always present (nullable)");
            anchors.put(placement.path("type").asText() + "#" + placement.path("blockNo").asInt(),
                    placement.path("anchorProductId"));
        }));
        assertEquals(ids.get(0).intValue(), anchors.get("CROSS_SELL#1").asInt(), "single source recommendation");
        assertTrue(anchors.get("CROSS_SELL#1").isInt());
        assertEquals(ids.get(0).intValue(), anchors.get("CROSS_SELL#2").asInt(), "the anchor of the source recommendation");
        assertTrue(anchors.get("CROSS_SELL#3").isNull(), "different anchors -> null");
        assertTrue(anchors.get("CROSS_SELL#4").isNull(), "manual placements -> null");
        assertTrue(anchors.get("CROSS_SELL#5").isNull(), "sourced plus manual -> null");
        assertTrue(anchors.get("BUNDLE#1").isNull(), "BUNDLE -> null");
        assertTrue(anchors.get("FBT#1").isNull(), "FBT -> null");
        assertEquals(7, anchors.size());
        String response = home.toString();
        for (String forbidden : List.of("recommendationId", "sourceRecommendationId", "anchor_product_id",
                "recommendationType", "reviewStatus", "policy", "evidence", "utility", "costPrice")) {
            assertFalse(response.contains(forbidden), "public projection must not contain " + forbidden);
        }
    }

    @Test
    void storeIconAndBannerAreExposedAsPublicImageUrlsInTheStoreListAndTheHomeView() throws Exception {
        int store = store("Branded " + UUID.randomUUID(), true);
        String slug = slug(store);
        String iconFile = UUID.randomUUID() + ".png", bannerFile = UUID.randomUUID() + ".jpg";
        jdbc.update("UPDATE store SET icon_key=?, banner_key=? WHERE store_id=?",
                "stores/" + store + "/" + iconFile, "stores/" + store + "/" + bannerFile, store);
        String icon = "/api/public/stores/" + store + "/images/" + iconFile;
        String banner = "/api/public/stores/" + store + "/images/" + bannerFile;

        JsonNode listed = findStore(json.readTree(mvc.perform(get("/api/storefront/stores"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()), slug);
        assertEquals(icon, listed.path("iconUrl").asText());
        assertEquals(banner, listed.path("bannerUrl").asText());
        assertEquals(5, listed.size());
        jdbc.update("UPDATE store SET industry='ELECTRONICS' WHERE store_id=?", store);
        mvc.perform(get("/api/storefront/" + slug + "/home")).andExpect(status().isOk())
                .andExpect(jsonPath("$.store.storeSlug").value(slug))
                .andExpect(jsonPath("$.store.industry").value("ELECTRONICS"))
                .andExpect(jsonPath("$.store.iconUrl").value(icon))
                .andExpect(jsonPath("$.store.bannerUrl").value(banner));

        // Each image is independent: a Store with only a banner has a null icon.
        jdbc.update("UPDATE store SET icon_key=NULL WHERE store_id=?", store);
        listed = findStore(json.readTree(mvc.perform(get("/api/storefront/stores"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()), slug);
        assertTrue(listed.path("iconUrl").isNull());
        assertEquals(banner, listed.path("bannerUrl").asText());

        // Visibility is unchanged: an INACTIVE Store is not listed and its home is 404, whatever its images.
        jdbc.update("UPDATE store SET status='INACTIVE' WHERE store_id=?", store);
        assertNull(findStore(json.readTree(mvc.perform(get("/api/storefront/stores"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()), slug));
        mvc.perform(get("/api/storefront/" + slug + "/home")).andExpect(status().isNotFound());
    }

    @Test
    void runtimeOpenApiDocumentsThePublicRoutes() throws Exception {
        JsonNode api = json.readTree(mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode paths = api.path("paths");
        for (String path : List.of("/api/storefront/stores", "/api/storefront/{storeSlug}/home",
                "/api/storefront/{storeSlug}/products", "/api/storefront/{storeSlug}/products/{productId}")) {
            assertTrue(paths.has(path), "Missing OpenAPI path " + path);
        }
        assertFalse(paths.has("/api/system/stores/{storeId}/storefront-visibility"),
                "Public visibility follows Store status; there is no separate toggle");
        for (String path : List.of("/api/storefront/stores", "/api/storefront/{storeSlug}/home",
                "/api/storefront/{storeSlug}/products", "/api/storefront/{storeSlug}/products/{productId}")) {
            JsonNode operation = paths.path(path).path("get");
            assertTrue(operation.has("security"), "Missing explicit public security override on " + path);
            assertTrue(operation.path("security").isArray());
            assertEquals(0, operation.path("security").size(), "Public route must not inherit bearer auth: " + path);
        }
        JsonNode post = paths.path("/api/storefront/{storeSlug}/cart/bundles").path("post");
        assertEquals("addStorefrontCartBundle", post.path("operationId").asText());
        assertEquals("#/components/schemas/BundleAddResult",
                post.at("/responses/200/content/application~1json/schema/$ref").asText());
        assertEquals(2, post.at("/responses/409/content/application~1json/schema/oneOf").size());
        assertTrue(api.at("/components/schemas/HomePlacement/properties/bundleKey").isObject());
        JsonNode productSchema = api.path("components").path("schemas").path("ProductCard");
        assertTrue(productSchema.path("properties").has("availability"));
        assertEquals("[\"AVAILABLE\",\"OUT_OF_STOCK\"]",
                productSchema.path("properties").path("availability").path("enum").toString());
        assertFalse(productSchema.path("properties").has("costPrice"));
        assertFalse(productSchema.path("properties").has("stockQuantity"));
        for (String schema : List.of("PublicStore", "StoreSummary")) {
            JsonNode properties = api.path("components").path("schemas").path(schema).path("properties");
            assertEquals(List.of("storeSlug", "name", "industry", "iconUrl", "bannerUrl"), propertyNames(properties), schema);
        }
        JsonNode storefrontPage = api.path("components").path("schemas").path("StorefrontProductPage");
        assertTrue(storefrontPage.path("properties").has("items"));
        JsonNode catalogPage = api.path("components").path("schemas").path("ProductPage");
        assertTrue(catalogPage.path("properties").has("content"));
        assertTrue(catalogPage.path("properties").has("totalPages"));
    }

    @Test
    void trackingUsesRenderedBlockContextAndDeduplicatesRetries() throws Exception {
        int store = store("Tracking " + UUID.randomUUID(), true);
        int foreign = store("Foreign " + UUID.randomUUID(), true);
        int actor = user("MERCHANDISER", store);
        int snapshot = snapshot(store, actor);
        int product = product(store, "Tracked product", false, "ACTIVE", null, null);
        batch(product, 4, "ACTIVE", null);
        long rec = recommendation(store, snapshot, actor, "BANNER", List.of(product), true);
        long layout = activeBundleLayout(store, snapshot, actor, List.of("BANNER"), List.of(rec), List.of(List.of(product)));
        String home = mvc.perform(get("/api/storefront/" + slug(store) + "/home"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode rendered = json.readTree(home).path("zones").get(0).path("placements").get(0);
        assertTrue(rendered.path("interactionKey").isTextual());
        String key = rendered.path("interactionKey").asText();
        String token = auth.token(users.findById(user("END_CUSTOMER", null))).accessToken();
        String interactionId = UUID.randomUUID().toString();
        var request = java.util.Map.of("interactionId",interactionId,"eventType","CLICK",
                "interactionKey",key,"productId",product);
        String path = "/api/storefront/" + slug(store) + "/interactions";
        for (int retry=0; retry<2; retry++) {
            mvc.perform(post(path).header("Authorization","Bearer " + token).contentType("application/json")
                            .content(json.writeValueAsString(request))).andExpect(status().isNoContent());
        }
        mvc.perform(post("/api/storefront/" + slug(foreign) + "/interactions")
                        .header("Authorization","Bearer " + token).contentType("application/json")
                        .content(json.writeValueAsString(request))).andExpect(status().isNotFound());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM storefront_event WHERE interaction_id=?",Integer.class,interactionId));
        assertEquals(layout, jdbc.queryForObject("SELECT layout_id FROM storefront_event WHERE interaction_id=?",Long.class,interactionId));
        assertEquals("BANNER", jdbc.queryForObject("SELECT block_type FROM storefront_event WHERE interaction_id=?",String.class,interactionId));
        assertEquals(1, jdbc.queryForObject("SELECT placement_position FROM storefront_event WHERE interaction_id=?",Integer.class,interactionId));
    }

    @Test
    void bannerAddRejectsSignedForeignAndStaleContexts() throws Exception {
        int store = store("Banner context " + UUID.randomUUID(), true);
        int foreign = store("Foreign banner " + UUID.randomUUID(), true);
        int actor = user("MERCHANDISER", store);
        int snapshot = snapshot(store, actor);
        int productId = product(store, "Banner product", false, "ACTIVE", null, null);
        batch(productId, 4, "ACTIVE", null);
        long rec = recommendation(store, snapshot, actor, "BANNER", List.of(productId), true);
        long layout = activeBundleLayout(store, snapshot, actor, List.of("BANNER"), List.of(rec), List.of(List.of(productId)));
        long campaign = jdbc.queryForObject("SELECT campaign_id FROM storefront_layout WHERE layout_id=?", Long.class, layout);
        String path = "/api/storefront/" + slug(store) + "/interactions";
        var type = InteractionKeys.BlockType.BANNER;
        var invalid = List.of(
                new InteractionKeys.Context(foreign, campaign, layout, 1, type, 1),
                new InteractionKeys.Context(store, campaign + 1000, layout, 1, type, 1),
                new InteractionKeys.Context(store, campaign, layout + 1000, 1, type, 1),
                new InteractionKeys.Context(store, campaign, layout, 999, type, 1),
                new InteractionKeys.Context(store, campaign, layout, 1, type, 999));
        for (int i = 0; i < invalid.size(); i++) {
            var event = java.util.Map.of("interactionId", UUID.randomUUID().toString(),
                    "eventType", "ADD_TO_CART_CLICK", "interactionKey", interactionKeys.issue(invalid.get(i)),
                    "productId", productId);
            var result = mvc.perform(post(path).contentType("application/json").content(json.writeValueAsString(event)));
            if (i == 0 || i == 4) result.andExpect(status().isNotFound());
            else result.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STOREFRONT_INTERACTION_STALE"));
        }
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM storefront_event WHERE store_id=?", Integer.class, store));
    }

    @Test
    void guestGroupIntentConcurrentRetryAndProductReuseKeepImmutableContext() throws Exception {
        int store = store("Group intent " + UUID.randomUUID(), true);
        int actor = user("MERCHANDISER", store);
        int snapshot = snapshot(store, actor);
        int reused = product(store, "Reused", false, "ACTIVE", null, null);
        int other = product(store, "Bundle member", false, "ACTIVE", null, null);
        batch(reused, 3, "ACTIVE", null);
        batch(other, 3, "ACTIVE", null);
        var zones = List.of("BANNER", "BUNDLE");
        long layout = activeBundleLayout(store, snapshot, actor, zones,
                List.of(recommendation(store, snapshot, actor, "BANNER", List.of(reused), true),
                        recommendation(store, snapshot, actor, "BUNDLE", List.of(reused, other), true)),
                List.of(List.of(reused), List.of(reused, other)));
        String base = "/api/storefront/" + slug(store);
        var home = json.readTree(mvc.perform(get(base + "/home")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        var keys = new java.util.HashMap<String, String>();
        home.path("zones").forEach(zone -> keys.put(zone.path("name").asText(),
                zone.path("placements").get(0).path("interactionKey").asText()));
        String groupId = UUID.randomUUID().toString();
        var group = java.util.Map.of("interactionId",groupId,"eventType","ADD_TO_CART_CLICK","interactionKey",keys.get("BUNDLE"));
        String body = json.writeValueAsString(group);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var barrier = new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.Callable<Integer> send = () -> {
                barrier.await(5, java.util.concurrent.TimeUnit.SECONDS);
                return mvc.perform(post(base + "/interactions").contentType("application/json").content(body))
                        .andReturn().getResponse().getStatus();
            };
            var first = pool.submit(send);
            var second = pool.submit(send);
            assertEquals(204, first.get(10, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(204, second.get(10, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM storefront_event WHERE interaction_id=?",Integer.class,groupId));
        assertNull(jdbc.queryForObject("SELECT product_id FROM storefront_event WHERE interaction_id=?",Integer.class,groupId));
        var frozen = jdbc.queryForMap("SELECT * FROM storefront_event WHERE interaction_id=?",groupId);
        for (String type : zones) {
            var click = java.util.Map.of("interactionId",UUID.randomUUID().toString(),"eventType","CLICK",
                    "interactionKey",keys.get(type),"productId",reused);
            mvc.perform(post(base + "/interactions").contentType("application/json").content(json.writeValueAsString(click)))
                    .andExpect(status().isNoContent());
        }
        assertEquals(List.of("BANNER","BUNDLE"), jdbc.queryForList("""
                SELECT block_type FROM storefront_event WHERE store_id=? AND product_id=? AND event_type='CLICK'
                ORDER BY block_type
                """,String.class,store,reused));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM storefront_event WHERE store_id=? AND event_type='BUNDLE_ADDED'",Integer.class,store));

        var bannerAdd = java.util.Map.of("interactionId",UUID.randomUUID().toString(),
                "eventType","ADD_TO_CART_CLICK","interactionKey",keys.get("BANNER"),"productId",reused);
        mvc.perform(post(base + "/interactions").contentType("application/json").content(json.writeValueAsString(bannerAdd)))
                .andExpect(status().isNoContent());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM storefront_event WHERE interaction_id=? AND block_type='BANNER'",
                Integer.class, bannerAdd.get("interactionId")));

        var conflict = java.util.Map.of("interactionId",groupId,"eventType","CLICK","interactionKey",keys.get("BANNER"),"productId",reused);
        mvc.perform(post(base + "/interactions").contentType("application/json").content(json.writeValueAsString(conflict)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STOREFRONT_INTERACTION_CONFLICT"));
        var badProduct = java.util.Map.of("interactionId",UUID.randomUUID().toString(),"eventType","CLICK",
                "interactionKey",keys.get("BANNER"),"productId",other);
        mvc.perform(post(base + "/interactions").contentType("application/json").content(json.writeValueAsString(badProduct)))
                .andExpect(status().isNotFound());
        var badEvent = java.util.Map.of("interactionId",UUID.randomUUID().toString(),"eventType","IMPRESSION","interactionKey",keys.get("BUNDLE"));
        mvc.perform(post(base + "/interactions").contentType("application/json").content(json.writeValueAsString(badEvent)))
                .andExpect(status().isBadRequest());
        String staff = auth.token(users.findById(actor)).accessToken();
        mvc.perform(post(base + "/interactions").header("Authorization","Bearer " + staff)
                .contentType("application/json").content(body)).andExpect(status().isForbidden());

        long campaign = jdbc.queryForObject("SELECT campaign_id FROM storefront_layout WHERE layout_id=?",Long.class,layout);
        jdbc.update("UPDATE campaign SET status='ENDED' WHERE campaign_id=?", campaign);
        mvc.perform(post(base + "/interactions").contentType("application/json").content(body))
                .andExpect(status().isNoContent());
        var stale = java.util.Map.of("interactionId",UUID.randomUUID().toString(),"eventType","ADD_TO_CART_CLICK","interactionKey",keys.get("BUNDLE"));
        mvc.perform(post(base + "/interactions").contentType("application/json").content(json.writeValueAsString(stale)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STOREFRONT_INTERACTION_STALE"));
        jdbc.update("UPDATE campaign SET status='ACTIVE' WHERE campaign_id=?", campaign);
        mvc.perform(post(base + "/interactions").contentType("application/json").content(json.writeValueAsString(stale)))
                .andExpect(status().isNoContent());
        assertEquals(frozen, jdbc.queryForMap("SELECT * FROM storefront_event WHERE interaction_id=?",groupId));
    }

    private int store(String name, boolean active) {
        jdbc.update("INSERT INTO store(name,slug,status) VALUES (?,?,?)", name,
                "f09-" + UUID.randomUUID().toString().substring(0, 13), active ? "ACTIVE" : "INACTIVE");
        return jdbc.queryForObject("SELECT MAX(store_id) FROM store", Integer.class);
    }

    private String slug(int store) {
        return jdbc.queryForObject("SELECT slug FROM store WHERE store_id=?", String.class, store);
    }

    private int product(int store, String name, boolean requiresExpiry, String status,
            String description, String imageUrl) {
        String sku = "P-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status,
                    description,image_url)
                VALUES (?,?,?,'each',?,10,2,?,?,?)
                """, store, sku, name, requiresExpiry, status, description, imageUrl);
        return jdbc.queryForObject("SELECT MAX(product_id) FROM product WHERE store_id=?", Integer.class, store);
    }

    private void batch(int productId, int quantity, String status, LocalDate expiry) {
        jdbc.update("""
                INSERT INTO inventory_batch(product_id,batch_code,received_at,expiry_date,
                    initial_quantity,remaining_quantity,status)
                VALUES (?, ?, CURRENT_TIMESTAMP, ?, ?, ?, ?)
                """, productId, "B-" + UUID.randomUUID(), expiry, quantity, quantity, status);
    }

    private int user(String role, Integer store) {
        var user = users.createPendingUser("F09 test", UUID.randomUUID() + "@example.test",
                role, store, null, null);
        jdbc.update("UPDATE app_user SET status='ACTIVE',email_verified_at=CURRENT_TIMESTAMP WHERE user_id=?", user.id());
        return user.id();
    }

    private int snapshot(int store, int actor) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        jdbc.update("""
                INSERT INTO utility_snapshot(store_id,created_by,range_start,range_end,as_of_date,
                    config_snapshot,source_hash,matrix_hash,total_weighted_utility,rounding_scale,status)
                VALUES (?,?,?,?,?,'{}',?,?,0,6,'READY')
                """, store, actor, today.minusDays(2), today.minusDays(1), today.minusDays(1),
                "a".repeat(64), "b".repeat(64));
        return jdbc.queryForObject("SELECT MAX(snapshot_id) FROM utility_snapshot WHERE store_id=?",
                Integer.class, store);
    }

    private long recommendation(int store, int snapshot, int actor, String type,
            List<Integer> productIds, boolean approved) {
        String id = UUID.randomUUID().toString().replace("-", "") + "a".repeat(32);
        String key = productIds.stream().sorted().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        String policy = """
                {"version":1,"maxBundleSize":4,"minSupportCount":2,"minSupportRatio":0.05,
                 "minConfidence":0.5,"minimumSellableQuantity":1,"ruleVersion":"F06_RULES_V1_1"}
                """;
        Integer anchor = "CROSS_SELL".equals(type) ? productIds.get(0) : null;
        jdbc.update("""
                INSERT INTO recommendation(store_id,utility_snapshot_id,identity_hash,canonical_key,type,
                    anchor_product_id,utility,rule_version,policy_version,policy_snapshot,evidence,generation_eligibility,
                    explanation,review_status,version,created_by,reviewed_by,reviewed_at,review_reason)
                VALUES (?,?,?,?,?,?,10,'F06_RULES_V1_1',1,?,'{}','{}','[]',?,1,?,?,?,?)
                """, store, snapshot, id, key, type, anchor, policy, approved ? "APPROVED" : "PENDING_REVIEW",
                actor, approved ? actor : null, approved ? java.sql.Timestamp.from(java.time.Instant.now()) : null,
                approved ? "approved for test" : null);
        long recommendationId = jdbc.queryForObject(
                "SELECT MAX(recommendation_id) FROM recommendation WHERE store_id=?", Long.class, store);
        for (Integer product : productIds) {
            jdbc.update("INSERT INTO recommendation_item(recommendation_id,store_id,product_id) VALUES (?,?,?)",
                    recommendationId, store, product);
        }
        return recommendationId;
    }

    private long activeBundleLayout(int store, int snapshot, int actor, List<String> types,
            List<Long> recommendationIds, List<List<Integer>> productBlocks) {
        jdbc.update("INSERT INTO campaign(store_id,utility_snapshot_id,name,created_by) VALUES (?,?,?,?)",
                store, snapshot, "Chosen campaign", actor);
        long campaign = jdbc.queryForObject("SELECT MAX(campaign_id) FROM campaign WHERE store_id=?",
                Long.class, store);
        jdbc.update("""
                INSERT INTO storefront_layout(store_id,campaign_id,utility_snapshot_id,role,status,version,name,created_by)
                VALUES (?,?,?,'A','READY',1,'Baseline',?)
                """, store, campaign, snapshot, actor);
        long layoutA = jdbc.queryForObject("SELECT MAX(layout_id) FROM storefront_layout WHERE store_id=?",
                Long.class, store);
        jdbc.update("""
                INSERT INTO storefront_layout(store_id,campaign_id,utility_snapshot_id,role,status,version,name,created_by)
                VALUES (?,?,?,'B','READY',1,'Selected',?)
                """, store, campaign, snapshot, actor);
        long layoutB = jdbc.queryForObject("SELECT MAX(layout_id) FROM storefront_layout WHERE store_id=?",
                Long.class, store);
        jdbc.update("UPDATE campaign SET layout_a_id=?,layout_b_id=?,selected_layout_id=?,decision='CHOOSE_B',"
                + "status='ACTIVE' WHERE store_id=? AND campaign_id=?",
                layoutA, layoutB, layoutB, store, campaign);

        var revision = new java.util.ArrayList<java.util.Map<String, Object>>();
        var nextPositionByZone = new java.util.HashMap<String, Integer>();
        int[] blockNumbers = new int[2];
        for (int i = 0; i < recommendationIds.size(); i++) {
            String zone = types.get(i);
            int zoneIndex = "FBT".equals(zone) ? 1 : 0;
            int blockNo = ++blockNumbers[zoneIndex];
            for (Integer productId : productBlocks.get(i)) {
                int position = nextPositionByZone.merge(zone, 1, Integer::sum);
                revision.add(java.util.Map.of("zone", zone, "blockNo", blockNo, "productId", productId));
                jdbc.update("""
                        INSERT INTO layout_placement(store_id,layout_id,utility_snapshot_id,recommendation_id,
                            product_id,zone,block_no,position)
                        VALUES (?,?,?,?,?,?,?,?)
                        """, store, layoutB, snapshot, recommendationIds.get(i), productId, zone,
                        blockNo, position);
            }
        }
        jdbc.update("""
                INSERT INTO storefront_layout_revision(store_id,layout_id,version,placements_json,content_sha256,created_by)
                VALUES (?,?,1,?,?,?)
                """, store, layoutB, json.valueToTree(revision).toString(), "c".repeat(64), actor);
        return layoutB;
    }

    private void placement(int store, long layout, int snapshot, Long recommendationId, int productId,
            String zone, int blockNo, int position) {
        jdbc.update("""
                INSERT INTO layout_placement(store_id,layout_id,utility_snapshot_id,recommendation_id,
                    product_id,zone,block_no,position)
                VALUES (?,?,?,?,?,?,?,?)
                """, store, layout, snapshot, recommendationId, productId, zone, blockNo, position);
    }

    private static List<String> propertyNames(JsonNode properties) {
        List<String> names = new java.util.ArrayList<>();
        properties.fieldNames().forEachRemaining(names::add);
        names.sort(java.util.Comparator.comparingInt(List.of("storeSlug", "name", "industry", "iconUrl", "bannerUrl")::indexOf));
        return names;
    }

    private JsonNode findStore(JsonNode stores, String slug) {
        for (JsonNode store : stores) if (slug.equals(store.path("storeSlug").asText())) return store;
        return null;
    }
}
