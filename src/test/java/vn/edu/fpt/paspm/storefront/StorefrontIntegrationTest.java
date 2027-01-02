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
                "/api/storefront/{storeSlug}/products", "/api/storefront/{storeSlug}/products/{productId}",
                "/api/storefront/{storeSlug}/category-shelves", "/api/storefront/{storeSlug}/products/{productId}/category-shelf")) {
            assertTrue(paths.has(path), "Missing OpenAPI path " + path);
        }
        assertFalse(paths.has("/api/system/stores/{storeId}/storefront-visibility"),
                "Public visibility follows Store status; there is no separate toggle");
        for (String path : List.of("/api/storefront/stores", "/api/storefront/{storeSlug}/home",
                "/api/storefront/{storeSlug}/products", "/api/storefront/{storeSlug}/products/{productId}",
                "/api/storefront/{storeSlug}/category-shelves", "/api/storefront/{storeSlug}/products/{productId}/category-shelf")) {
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

    private String shelfCart(int store, int customer, List<Integer> products) {
        jdbc.update("INSERT INTO shopping_cart(store_id,customer_user_id) VALUES (?,?)", store, customer);
        long cart = jdbc.queryForObject("SELECT cart_id FROM shopping_cart WHERE store_id=? AND customer_user_id=?",
                Long.class, store, customer);
        for (int product : products) jdbc.update(
                "INSERT INTO shopping_cart_item(store_id,cart_id,product_id,quantity) VALUES (?,?,?,1)", store,cart,product);
        return "Bearer " + auth.token(users.findById(customer)).accessToken();
    }

    @Test void cartCategoriesRotateNewestFirstWithoutExposingOtherCarts() throws Exception {
        int store = store("Shelf cart", true), customer = user("END_CUSTOMER", null);
        var a = shelfProducts(store, shelfCategory(store, "Alpha"), 5);
        var b = shelfProducts(store, shelfCategory(store, "Bravo"), 5);
        String bearer = shelfCart(store, customer, List.of(a.get(0), b.get(0)));
        String base = "/api/storefront/" + slug(store) + "/cart/";
        String path = base + "category-shelf";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).param("customerId", "1").header("Authorization", bearer)).andExpect(status().isBadRequest());
        mvc.perform(get(path).header("Authorization", bearer)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$[0].products.length()").value(8))
                .andExpect(jsonPath("$[0].products[0].productId").value(b.get(4)))
                .andExpect(jsonPath("$[0].products[1].productId").value(a.get(4)))
                .andExpect(jsonPath("$[0].products[2].productId").value(b.get(3)));
        mvc.perform(get(base+"related-products").header("Authorization",bearer)).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        String second = shelfCart(store, user("END_CUSTOMER", null), a);
        mvc.perform(get(path).header("Authorization",second)).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        int other = store("Other cart",true);
        mvc.perform(get("/api/storefront/"+slug(other)+"/cart/category-shelf").header("Authorization",bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        int actor = user("MERCHANDISER", store);
        frozenSale(store, snapshot(store,actor), b.get(1), 10, 1);
        mvc.perform(get(path).header("Authorization", bearer)).andExpect(jsonPath("$[0].products[0].productId").value(b.get(1)));
        mvc.perform(get(path).param("exclude",b.get(1).toString()).header("Authorization", bearer))
                .andExpect(jsonPath("$[0].products[0].productId").value(b.get(2)));
    }

    @Test void coldHomeCountsDistinctTimelyProductsAndProtectsTheMinimum() throws Exception {
        int store = store("Timely", true);
        shelfProducts(store, shelfCategory(store, "Alpha"), 7);
        var small = shelfProducts(store, shelfCategory(store, "Beta"), 4);
        var large = shelfProducts(store, shelfCategory(store, "Zulu"), 5);
        var today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        for (int id : List.of(small.get(0), large.get(0))) {
            jdbc.update("UPDATE product SET requires_expiry=TRUE WHERE product_id=?", id);
            jdbc.update("UPDATE inventory_batch SET expiry_date=?, push_day=? WHERE product_id=?", today.plusDays(2), today, id);
        }
        var rows = shelves("/api/storefront/" + slug(store) + "/category-shelves");
        assertEquals(List.of("Zulu", "Beta", "Alpha"), List.of(
                rows.at("/0/name").asText(), rows.at("/1/name").asText(), rows.at("/2/name").asText()));
        assertEquals(4, rows.at("/0/products").size());
        assertFalse(rows.at("/0/products").findValuesAsText("productId").contains(large.get(0).toString()));
        assertTrue(rows.at("/1/products").findValuesAsText("productId").contains(small.get(0).toString()));
    }

    @Test void coldShelvesUsePushDaySeasonThenNewestAndDominantTitle() throws Exception {
        int store = store("Cold start", true);
        var ids = shelfProducts(store, shelfCategory(store,"Fruit"),5);
        int actor = user("MERCHANDISER",store);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        jdbc.update("UPDATE product SET requires_expiry=TRUE WHERE product_id=?",ids.get(0));
        jdbc.update("UPDATE inventory_batch SET expiry_date=?,push_day=? WHERE product_id=?",today.plusDays(2),today,ids.get(0));
        jdbc.update("INSERT INTO season(store_id,name,start_date,end_date,weight,created_by,updated_by) VALUES (?,?,?,?,1,?,?)",
                store,"Now",today.minusDays(1),today.plusDays(1),actor,actor);
        jdbc.update("INSERT INTO product_season(store_id,product_id,season_id,assigned_by) SELECT store_id,?,season_id,created_by FROM season WHERE store_id=?",ids.get(1),store);
        String base = "/api/storefront/" + slug(store);
        var row = shelves(base+"/products/"+ids.get(2)+"/category-shelf").get(0);
        assertEquals("MORE_FROM_STORE", row.path("type").asText());
        assertFalse(row.has("title"));
        assertEquals(List.of(ids.get(0),ids.get(1),ids.get(4),ids.get(3)), row.path("products").findValues("productId").stream().map(JsonNode::asInt).toList());
        String bearer = shelfCart(store,user("END_CUSTOMER",null), List.of(ids.get(2)));
        mvc.perform(get(base+"/cart/category-shelf").header("Authorization",bearer))
                .andExpect(jsonPath("$[0].type").value("MORE_FROM_STORE"))
                .andExpect(jsonPath("$[0].products[0].productId").value(ids.get(0)));
    }

    @Test void displayedLayoutRowsExcludeOnlyVisibleTargetsForDetailAndCart() throws Exception {
        for (var types : List.of(List.of("FBT"),List.of("CROSS_SELL"),List.of("FBT","CROSS_SELL"))) {
            int store = store("Placed " + types,true), actor = user("MERCHANDISER",store), snap = snapshot(store,actor);
            var ids = shelfProducts(store,shelfCategory(store,"Snacks"),6);
            var blocks = types.stream().map(type -> List.of(ids.get(0),ids.get(type.equals("FBT") ? 1 : 2))).toList();
            var recs = types.stream().map(type -> recommendation(store,snap,actor,type,blocks.get(types.indexOf(type)),true)).toList();
            activeBundleLayout(store,snap,actor,types,recs,blocks);
            String base = "/api/storefront/" + slug(store);
            String bearer = shelfCart(store,user("END_CUSTOMER",null), List.of(ids.get(0)));
            for (String scope : List.of("/products/"+ids.get(0),"/cart")) {
                mvc.perform(get(base+scope+"/related-products").header("Authorization",bearer))
                        .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
                var result = mvc.perform(get(base+scope+"/category-shelf").header("Authorization",bearer))
                        .andExpect(status().isOk()).andReturn();
                var actual = json.readTree(result.getResponse().getContentAsString()).findValues("productId").stream().map(JsonNode::asInt).toList();
                assertEquals(ids.stream().filter(id -> blocks.stream().noneMatch(block -> block.contains(id))).toList(),actual);
            }
        }
    }

    private int shelfCategory(int store, String name) {
        jdbc.update("INSERT INTO category(store_id,name,status) VALUES(?,?,'ACTIVE')", store, name);
        return jdbc.queryForObject("SELECT category_id FROM category WHERE store_id=? AND name=?", Integer.class, store, name);
    }

    private List<Integer> shelfProducts(int store, int category, int count) {
        var ids = new java.util.ArrayList<Integer>();
        for (int n = 0; n < count; n++) {
            int id = product(store, "Item " + (char) ('A' + n), false, "ACTIVE", null, null);
            jdbc.update("UPDATE product SET category_id=? WHERE product_id=?", category, id);
            batch(id, 2, "ACTIVE", null);
            ids.add(id);
        }
        return ids;
    }

    private void frozenSale(int store, int snapshot, int product, int base, int weight) {
        jdbc.update("""
                INSERT INTO sales_transaction(store_id,source_system,source_order_id,occurred_at,status,f03_eligible,total_amount,content_sha256)
                VALUES (?,'TEST',?,CURRENT_TIMESTAMP,'COMPLETED',TRUE,10,?)
                """, store, UUID.randomUUID().toString(), "f".repeat(64));
        int tx = jdbc.queryForObject("SELECT MAX(transaction_id) FROM sales_transaction WHERE store_id=?", Integer.class, store);
        jdbc.update("""
                INSERT INTO utility_matrix_item(snapshot_id,transaction_id,product_id,quantity,base_utility,expiry_status,weight_value,weighted_utility)
                VALUES (?,?,?,1,?,'NOT_APPLICABLE',?,?)
                """, snapshot, tx, product, base, weight, base * weight);
    }

    private JsonNode shelves(String url) throws Exception {
        String text = mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(text.matches("(?is).*(utility|weight|cost|rank|snapshot|reason|interactionKey|profit).*"));
        return json.readTree(text);
    }

    @Test void categoryShelvesShareProductPricesAndOffers() throws Exception {
        int store = store("Offer shelf", true), actor = user("MERCHANDISER", store);
        var ids = shelfProducts(store, shelfCategory(store, "Jam"), 4);
        shelfProducts(store, shelfCategory(store, "Tea"), 4);
        int snapshot = snapshot(store, actor);
        long layout = activeBundleLayout(store, snapshot, actor, List.of(), List.of(), List.of());
        long campaign = jdbc.queryForObject("SELECT campaign_id FROM storefront_layout WHERE layout_id=?", Long.class, layout);
        insertFrozenOffer(store, campaign, layout, "PRODUCT", ids.get(0), "8.00", actor, Instant.now());
        String path = "/api/storefront/" + slug(store);
        var card = shelves(path + "/category-shelves").at("/0/products/0");
        assertEquals(8, card.at("/promotion/promotionalPrice").asInt());
        assertEquals(card, shelves(path + "/products/" + ids.get(1) + "/category-shelf").at("/0/products/0"));
        assertEquals(card, shelves(path + "/products/" + ids.get(0)));
    }

    @Test void categoryShelvesRankAllSellableMembersAndFollowCurrentCategory() throws Exception {
        int store = store("Shelf order", true), actor = user("MERCHANDISER", store);
        int a = shelfCategory(store, "Alpha"), b = shelfCategory(store, "Beta");
        var many = shelfProducts(store, a, 10);
        var few = shelfProducts(store, b, 4);
        String path = "/api/storefront/" + slug(store) + "/category-shelves";
        assertEquals("Alpha", shelves(path).at("/0/name").asText());
        int first = snapshot(store, actor);
        for (int id : many) frozenSale(store, first, id, 2, 1);
        frozenSale(store, first, few.get(3), 6, 2);
        frozenSale(store, first, few.get(3), 5, 2);
        frozenSale(store, first, few.get(2), 13, 1);
        JsonNode result = shelves(path);
        assertEquals("Beta", result.at("/0/name").asText());
        assertEquals(few.get(3).intValue(), result.at("/0/products/0/productId").asInt());
        assertEquals(few.get(0).intValue(), result.at("/0/products/2/productId").asInt());
        assertEquals(8, result.at("/1/products").size());
        int newest = snapshot(store, actor);
        frozenSale(store, newest, few.get(0), 19, 1);
        for (int id : many) frozenSale(store, newest, id, 2, 1);
        assertEquals("Alpha", shelves(path).at("/0/name").asText(), "20 beats 19 even though only eight cards are shown");
        activeBundleLayout(store, first, actor, List.of(), List.of(), List.of());
        assertEquals("Beta", shelves(path).at("/0/name").asText());
        jdbc.update("UPDATE product SET category_id=? WHERE product_id=?", a, few.get(3));
        assertEquals(0, shelves(path).size());
        shelfProducts(store, b, 1);
        assertEquals(few.get(3).intValue(), shelves(path).at("/0/products/0/productId").asInt());
    }

    @Test void categoryShelvesRespectStoreLimitsAndCurrentEligibility() throws Exception {
        int store = store("Shelf limits", true), actor = user("MERCHANDISER", store);
        int other = store("Elsewhere", true);
        int foreign = shelfProducts(other, shelfCategory(other, "AAA"), 5).get(0);
        String base = "/api/storefront/" + slug(store);
        String path = base + "/category-shelves";
        var ids = shelfProducts(store, shelfCategory(store, "Bravo"), 4);
        assertEquals(0, shelves(path).size());
        int cat = shelfCategory(store, "Alpha");
        var p = shelfProducts(store, cat, 8);
        jdbc.update("UPDATE product SET status='INACTIVE' WHERE product_id=?", p.get(0));
        jdbc.update("UPDATE product SET deleted_at=CURRENT_TIMESTAMP,deleted_by=? WHERE product_id=?", actor, p.get(1));
        jdbc.update("UPDATE inventory_batch SET expiry_date=? WHERE product_id=?", LocalDate.now().minusDays(1), p.get(2));
        jdbc.update("UPDATE inventory_batch SET remaining_quantity=0 WHERE product_id=?", p.get(3));
        assertEquals(4, shelves(path).at("/0/products").size());
        assertEquals(p.get(7).intValue(), shelves(path).at("/0/products/0/productId").asInt());
        String detail = base + "/products/" + p.get(3) + "/category-shelf";
        assertEquals(4, shelves(detail).at("/0/products").size());
        jdbc.update("UPDATE product SET category_id=NULL WHERE product_id=?", p.get(4));
        assertEquals(0, shelves(path).size());
        assertEquals(0, shelves(base + "/products/" + p.get(4) + "/category-shelf").size());
        jdbc.update("UPDATE category SET status='INACTIVE' WHERE category_id=?", cat);
        assertEquals(0, shelves(detail).size());
        for (int id : List.of(foreign, p.get(0), p.get(1), 999999))
            mvc.perform(get(base + "/products/" + id + "/category-shelf")).andExpect(status().isNotFound());
        for (String slug : List.of("missing-store", slug(store("Closed", false))))
            mvc.perform(get("/api/storefront/" + slug + "/category-shelves")).andExpect(status().isNotFound());
        for (int n = 1; n <= 7; n++) shelfProducts(store, shelfCategory(store, "Group " + n), 4);
        jdbc.update("UPDATE product SET name='Same' WHERE category_id=(SELECT category_id FROM category WHERE store_id=? AND name='Bravo')", store);
        JsonNode result = shelves(path);
        assertEquals(3, result.size());
        assertEquals("CATEGORY", result.at("/0/type").asText());
        assertFalse(result.get(0).has("title"));
        assertEquals(ids.get(3).intValue(), result.at("/0/products/0/productId").asInt());
        assertEquals("Group 2", result.at("/2/name").asText());
    }

    @Test void categoryShelfExcludesDisplayedRelatedProductsBeforeTakingEight() throws Exception {
        int store = store("Shelf detail", true), actor = user("MERCHANDISER", store);
        int snapshot = snapshot(store, actor);
        var ids = shelfProducts(store, shelfCategory(store, "Tea"), 12);
        var fbt = List.of(ids.get(0), ids.get(1));
        var cross = List.of(ids.get(0), ids.get(2));
        activeBundleLayout(store, snapshot, actor, List.of("FBT", "CROSS_SELL"), List.of(
                recommendation(store, snapshot, actor, "FBT", fbt, true),
                recommendation(store, snapshot, actor, "CROSS_SELL", cross, true)), List.of(fbt, cross));
        String base = "/api/storefront/" + slug(store) + "/products/";
        var rows = shelves(base + ids.get(0) + "/category-shelf").at("/0/products");
        assertEquals(8, rows.size());
        for (int n = 0; n < 8; n++) assertEquals(ids.get(n + 3).intValue(), rows.get(n).path("productId").asInt());
        int only = shelfProducts(store, shelfCategory(store, "Solo"), 1).get(0);
        assertEquals(0, shelves(base + only + "/category-shelf").size());
    }

    @Test void sharedLayoutExamplesMatchCustomerSelectors() throws Exception {
        record Example(String name, List<Integer> starts, boolean cart,
                       StorefrontContracts.HomeView home, List<Integer> expected) {}
        try (var stream = getClass().getResourceAsStream("/fixtures/shelf-layouts.json")) {
            for (var example : json.readValue(stream, Example[].class)) {
                assertEquals(example.expected(), List.copyOf(ShelfService.placed(example.home(),
                        example.starts(), example.cart())), example.name());
            }
        }
    }

    @Test void onlyShownCategoriesCanDominateAndExactlyHalfIsNotEnough() throws Exception {
        int store = store("Title", true);
        var large = shelfProducts(store, shelfCategory(store, "A"), 6);
        int small = shelfCategory(store, "B");
        var other = shelfProducts(store, small, 4);
        String base = "/api/storefront/" + slug(store);
        String token = shelfCart(store, user("END_CUSTOMER", null), List.of(other.get(0)));
        var row = shelves(base + "/products/" + other.get(0) + "/category-shelf").get(0);
        assertEquals("B", row.get("name").asText());
        assertEquals("MORE_IN", row.path("type").asText());
        mvc.perform(get(base + "/cart/category-shelf").header("Authorization", token))
                .andExpect(jsonPath("$[0].type").value("CART"));
        String detail = base + "/products/" + large.get(0) + "/category-shelf";
        assertEquals("MORE_FROM_STORE", shelves(detail).at("/0/type").asText());
        shelfProducts(store, small, 2);
        assertEquals("MORE_IN", shelves(detail).at("/0/type").asText());
    }

    @Test void highestThreeTotalsWinEvenWhenTheirNamesSortLast() throws Exception {
        int store = store("Top three", true);
        int snap = snapshot(store, user("MERCHANDISER", store));
        for (int n = 1; n <= 6; n++) {
            var members = shelfProducts(store, shelfCategory(store, "Group " + n), 4);
            frozenSale(store, snap, members.get(0), n, 1);
        }
        var result = shelves("/api/storefront/" + slug(store) + "/category-shelves");
        assertEquals(List.of("Group 6", "Group 5", "Group 4"),
                java.util.stream.StreamSupport.stream(result.spliterator(), false).map(row -> row.get("name").asText()).toList());
    }

    @Test void detailExcludesRelatedComboMembersBeforeFillingAndHidesEmptyRows() throws Exception {
        for (int count : List.of(2, 10)) {
            int store = store("Combo", true), actor = user("MERCHANDISER", store), snap = snapshot(store, actor);
            var members = shelfProducts(store, shelfCategory(store, "Jam"), count);
            var combo = members.subList(0, 2);
            activeBundleLayout(store, snap, actor, List.of("BUNDLE"),
                    List.of(recommendation(store, snap, actor, "BUNDLE", combo, true)), List.of(combo));
            var row = shelves("/api/storefront/" + slug(store) + "/products/" + members.get(0) + "/category-shelf");
            assertEquals(members.subList(2, count), row.findValues("productId").stream().map(JsonNode::asInt).toList());
            if (count == 2) assertTrue(row.isEmpty());
        }
    }

    private void operationalCampaign(int store, int actor) {
        jdbc.update("""
                INSERT INTO campaign(store_id,name,created_by,campaign_source,priority_mode,priority_reference_date)
                VALUES (?,'Test',?,'OPERATIONAL','COMBINED',CURRENT_DATE)
                """, store, actor);
        long campaign = jdbc.queryForObject("SELECT campaign_id FROM campaign WHERE store_id=?", Long.class, store);
        jdbc.update("INSERT INTO storefront_layout(store_id,campaign_id,role,status,version,name,created_by) VALUES (?,?,'A','READY',1,'A',?)", store,campaign,actor);
        long layout = jdbc.queryForObject("SELECT layout_id FROM storefront_layout WHERE campaign_id=?", Long.class,campaign);
        jdbc.update("UPDATE campaign SET layout_a_id=?,selected_layout_id=?,decision='KEEP_A',status='ACTIVE' WHERE campaign_id=?",layout,layout,campaign);
    }

    @Test void operationalCampaignWithoutSnapshotKeepsItsShelfOrder() throws Exception {
        int store = store("Campaign without snapshot", true), actor = user("MERCHANDISER", store);
        shelfProducts(store, shelfCategory(store, "Alpha"), 4);
        shelfProducts(store, shelfCategory(store, "Beta"), 5);
        var timely = shelfProducts(store, shelfCategory(store, "Zulu"), 6);
        var today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        jdbc.update("UPDATE product SET requires_expiry=TRUE WHERE product_id=?", timely.get(5));
        jdbc.update("UPDATE inventory_batch SET expiry_date=?, push_day=? WHERE product_id=?", today.plusDays(2), today, timely.get(5));
        String path = "/api/storefront/" + slug(store) + "/category-shelves";
        assertEquals(List.of("Zulu", "Beta", "Alpha"), shelfNames(path));
        operationalCampaign(store, actor);
        assertEquals(List.of("Alpha", "Beta", "Zulu"), shelfNames(path));
        assertEquals(6, shelves(path).at("/2/products").size());
    }

    private List<String> shelfNames(String path) throws Exception {
        return java.util.stream.StreamSupport.stream(shelves(path).spliterator(), false)
                .map(row -> row.path("name").asText()).toList();
    }

    @Test void categoryShelvesUseNewestSnapshotForOperationalCampaign() throws Exception {
        int store = store("Shelf operations", true), actor = user("MERCHANDISER", store);
        var a = shelfProducts(store, shelfCategory(store, "A"), 4);
        var b = shelfProducts(store, shelfCategory(store, "B"), 4);
        frozenSale(store, snapshot(store, actor), a.get(0), 50, 1);
        frozenSale(store, snapshot(store, actor), b.get(0), 4, 1);
        operationalCampaign(store, actor);
        assertEquals("B", shelves("/api/storefront/" + slug(store) + "/category-shelves").at("/0/name").asText());
        String bearer = shelfCart(store, user("END_CUSTOMER", null), List.of(b.get(2)));
        String base = "/api/storefront/" + slug(store);
        for (String scope : List.of("/products/" + b.get(2), "/cart")) {
            mvc.perform(get(base + scope + "/category-shelf").header("Authorization", bearer))
                    .andExpect(status().isOk()).andExpect(jsonPath("$[0].products[0].productId").value(b.get(0)));
            mvc.perform(get(base + scope + "/related-products").header("Authorization", bearer))
                    .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        }
    }

    @Test void noCategoryOrInactiveCategoryNeverCreatesProductOrCartShelves() throws Exception {
        int store = store("Uncategorised", true);
        int category = shelfCategory(store, "Fruit");
        var ids = shelfProducts(store, category, 5);
        String bearer = shelfCart(store, user("END_CUSTOMER", null), List.of(ids.get(0)));
        String base = "/api/storefront/" + slug(store);
        jdbc.update("UPDATE category SET status='INACTIVE' WHERE category_id=?", category);
        for (boolean unassigned : List.of(false, true)) {
            if (unassigned) jdbc.update("UPDATE product SET category_id=NULL WHERE product_id=?", ids.get(0));
            for (String scope : List.of("/products/" + ids.get(0), "/cart")) {
                for (String route : List.of("/category-shelf", "/related-products")) {
                    mvc.perform(get(base + scope + route).header("Authorization", bearer))
                            .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
                }
            }
        }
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
