package vn.edu.fpt.paspm.layout;

import vn.edu.fpt.paspm.storefront.checkout.OrderFixture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import vn.edu.fpt.paspm.auth.AuthService;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.RecType;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.RecView;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.ReviewStatus;
import vn.edu.fpt.paspm.recommendation.RecommendationService;
import vn.edu.fpt.paspm.user.UserRepository;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:f07f08;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.flyway.enabled=true",
        "paspm.jwt-secret=01234567890123456789012345678901",
        "paspm.otp-secret=test-only-otp-key-with-at-least-thirty-two-bytes",
        "paspm.bootstrap-email=", "paspm.bootstrap-password=",
        "paspm.store-time-zone=Asia/Ho_Chi_Minh"
})
@AutoConfigureMockMvc
class LayoutCampaignIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired AuthService auth;
    @Autowired ObjectMapper json;
    @Autowired LayoutPolicyProperties layoutPolicy;
    @Autowired PrioritySectionRanking priorityRanking;
    @MockitoBean RecommendationService recommendations;
    @MockitoSpyBean LayoutCampaignRepository campaignRepository;

    int storeId;
    int foreignStoreId;
    int snapshotId;
    long runId;
    List<Integer> products;
    String merchantToken;
    String adminToken;
    String foreignToken;
    int merchantUserId;
    int adminUserId;
    LocalDate trainingDay;
    LocalDate today;

    @BeforeEach
    void setUp() throws Exception {
        reset(recommendations);
        today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        trainingDay = today.minusDays(5);
        storeId = store("F07 Store");
        foreignStoreId = store("F07 Foreign");
        merchantToken = token("MERCHANDISER", storeId);
        adminToken = token("STORE_ADMIN", storeId);
        foreignToken = token("MERCHANDISER", foreignStoreId);

        products = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            jdbc.update("""
                    INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status)
                    VALUES (?,?,?,'each',FALSE,10,1,'ACTIVE')
                    """, storeId, "LAYOUT-" + i, "Layout product " + i);
            int product = jdbc.queryForObject("SELECT MAX(product_id) FROM product", Integer.class);
            products.add(product);
            jdbc.update("""
                    INSERT INTO inventory_batch(product_id,batch_code,received_at,initial_quantity,remaining_quantity,status)
                    VALUES (?, ?, CURRENT_TIMESTAMP, 10, 10, 'ACTIVE')
                    """, product, "AVAILABLE-" + i);
        }
        transaction(trainingDay, products, new String[] {"10.00", "10.00", "5.00"}, new String[] {"2.00", "4.00", "1.00"});
        transaction(trainingDay, List.of(products.get(1)), new String[] {"10.00"}, new String[] {"4.00"});
        snapshotId = createSnapshot();
        runId = miningRun(snapshotId, "COMPLETED");
    }

    @Test
    void priorityRankingReadsOnlyStoreLocalInventoryAndSeasonsWithoutMining() {
        int first = products.get(0), second = products.get(1), third = products.get(2);
        jdbc.update("UPDATE inventory_batch SET expiry_date=?,push_day=? WHERE product_id=?",
                today, today, first);
        jdbc.update("UPDATE inventory_batch SET expiry_date=?,push_day=? WHERE product_id=?",
                today.plusDays(1), today.minusDays(1), second);
        jdbc.update("UPDATE inventory_batch SET expiry_date=?,push_day=? WHERE product_id=?",
                today.plusDays(2), today.plusDays(1), third);
        jdbc.update("""
                INSERT INTO inventory_batch(product_id,batch_code,received_at,expiry_date,push_day,initial_quantity,remaining_quantity,status)
                VALUES (?,'BLOCKED-PRIORITY',CURRENT_TIMESTAMP,?,?,10,10,'BLOCKED')
                """, second, today, today);
        int high = prioritySeason("Today high", today, today, "0.6");
        int low = prioritySeason("Today low", today.minusDays(2), today, "0.3");
        int future = prioritySeason("Future", today.plusDays(1), today.plusDays(3), "1.0");
        assignSeason(first, high);
        assignSeason(first, low);
        assignSeason(second, high);
        assignSeason(third, low);
        assignSeason(third, future);
        var combined = priorityRanking.rank(storeId, today, PrioritySectionRanking.Mode.COMBINED);
        assertEquals(List.of(first, second), combined.expiry().stream().map(row -> row.productId()).toList());
        assertEquals(List.of(first, second, third), combined.seasonal().stream().map(row -> row.productId()).toList());
        assertEquals(List.of(1, 2), combined.expiry().stream().map(row -> row.position()).toList());
        assertEquals(today, combined.expiry().get(0).batches().get(0).expiryDate());
        assertEquals(1, combined.expiry().get(1).batches().size(), "blocked batch must not appear in evidence");
        assertEquals(List.of(high, low), combined.seasonal().get(0).seasons().stream().map(row -> row.seasonId()).toList());
        assertEquals(today, combined.referenceDate());
        assertEquals(combined.expiry(), priorityRanking.rank(storeId, today, PrioritySectionRanking.Mode.EXPIRY_ONLY).expiry());
        assertEquals(combined.seasonal(), priorityRanking.rank(storeId, today, PrioritySectionRanking.Mode.SEASONAL_ONLY).seasonal());
        assertEquals(List.of(), priorityRanking.rank(foreignStoreId, today, PrioritySectionRanking.Mode.COMBINED).expiry());
        assertEquals(List.of(), priorityRanking.rank(foreignStoreId, today, PrioritySectionRanking.Mode.COMBINED).seasonal());
        var tomorrow = priorityRanking.rank(storeId, today.plusDays(1), PrioritySectionRanking.Mode.COMBINED);
        assertEquals(List.of(second, third), tomorrow.expiry().stream().map(row -> row.productId()).toList());
        assertEquals(List.of(third), tomorrow.seasonal().stream().map(row -> row.productId()).toList());

        // Cold start requires no ranking-specific utility or transaction data.
        int cold = store("Priority Cold Store");
        jdbc.update("""
                INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status)
                VALUES (?,'COLD-PRI','Cold priority product','each',TRUE,10,1,'ACTIVE')
                """, cold);
        int coldProduct = jdbc.queryForObject("SELECT product_id FROM product WHERE store_id=?", Integer.class, cold);
        jdbc.update("""
                INSERT INTO inventory_batch(product_id,batch_code,received_at,expiry_date,push_day,initial_quantity,remaining_quantity,status)
                VALUES (?,'COLD-BATCH',CURRENT_TIMESTAMP,?,?,10,10,'ACTIVE')
                """, coldProduct, today, today);
        assertEquals(List.of(coldProduct), priorityRanking.rank(cold, today, PrioritySectionRanking.Mode.COMBINED)
                .expiry().stream().map(row -> row.productId()).toList());
    }

    @Test
    void priorityGenerationKeepsEvidenceByValueAndRechecksSellingSafetyOnNewRuns() {
        int first = products.get(0), second = products.get(1), third = products.get(2);
        int season = prioritySeason("Priority generation", today.minusDays(1), today.plusDays(1), "0.7");
        for (int product : List.of(first, second, third)) {
            assignSeason(product, season);
            jdbc.update("UPDATE inventory_batch SET expiry_date=?,push_day=? WHERE product_id=?",
                    today.plusDays(1), today, product);
        }
        var saved = priorityRanking.rank(storeId, today, PrioritySectionRanking.Mode.COMBINED);
        // Equal expiry and equal weight both use Product ID, independently of placement order.
        assertEquals(List.of(first, second, third), saved.expiry().stream().map(row -> row.productId()).toList());
        assertEquals(List.of(first, second, third), saved.seasonal().stream().map(row -> row.productId()).toList());

        jdbc.update("UPDATE inventory_batch SET remaining_quantity=0 WHERE product_id=?", first);
        jdbc.update("UPDATE product SET deleted_at=CURRENT_TIMESTAMP,deleted_by=? WHERE product_id=?", adminUserId, second);
        jdbc.update("UPDATE product SET requires_expiry=TRUE WHERE product_id=?", third);
        jdbc.update("""
                INSERT INTO inventory_batch(product_id,batch_code,received_at,initial_quantity,remaining_quantity,status)
                VALUES (?,'PRIORITY-MISSING-EXPIRY',CURRENT_TIMESTAMP,10,10,'ACTIVE')
                """, third);
        jdbc.update("UPDATE season SET weight=?,version=version+1 WHERE season_id=?", new BigDecimal("0.2"), season);

        var rechecked = priorityRanking.rank(storeId, today, PrioritySectionRanking.Mode.COMBINED);
        assertEquals(List.of(), rechecked.expiry());
        assertEquals(List.of(), rechecked.seasonal());
        assertEquals(10L, saved.expiry().get(0).batches().get(0).remainingQuantity());
        var frozenSeason = saved.seasonal().get(0).seasons().get(0);
        assertEquals(1L, frozenSeason.version());
        assertEquals(0, new BigDecimal("0.7").compareTo(frozenSeason.weight()));
    }

    @Test
    void stockPriorityIsAThirdListOfSellableOptionalExpiryProducts() {
        int first = products.get(0), second = products.get(1), third = products.get(2);
        jdbc.update("UPDATE product SET requires_expiry=FALSE,stock_priority=0.4 WHERE store_id=?", storeId);
        jdbc.update("UPDATE product SET stock_priority=0.9 WHERE product_id=?", third);
        jdbc.update("UPDATE inventory_batch SET expiry_date=NULL,push_day=NULL WHERE product_id IN (?,?,?)", first, second, third);
        assertEquals(List.of(third, first, second), stockIds(storeId, today), "highest priority first, then product ID");
        var combined = priorityRanking.rank(storeId, today, PrioritySectionRanking.Mode.COMBINED);
        var only = priorityRanking.rank(storeId, today, PrioritySectionRanking.Mode.STOCK_ONLY);
        assertEquals("PRIORITY_SECTIONS_V2", combined.policyVersion());
        assertEquals(combined.stock(), only.stock());
        assertEquals(List.of(1, 2, 3), only.stock().stream().map(row -> row.position()).toList());
        assertEquals(0, new BigDecimal("0.9").compareTo(only.stock().get(0).stockPriority()));
        assertEquals(10, only.stock().get(0).sellableQuantity());
        assertEquals(List.of(), only.expiry());
        assertEquals(List.of(), only.seasonal());
        for (var other : List.of(PrioritySectionRanking.Mode.EXPIRY_ONLY, PrioritySectionRanking.Mode.SEASONAL_ONLY)) {
            assertEquals(List.of(), priorityRanking.rank(storeId, today, other).stock());
        }
        assertEquals(List.of(), stockIds(foreignStoreId, today));

        jdbc.update("UPDATE product SET stock_priority=0 WHERE product_id=?", first);
        assertEquals(List.of(third, second), stockIds(storeId, today), "0 means no priority");
        jdbc.update("UPDATE product SET requires_expiry=TRUE WHERE product_id=?", second);
        assertEquals(List.of(third), stockIds(storeId, today), "required expiry uses the expiry list");
        jdbc.update("UPDATE inventory_batch SET expiry_date=? WHERE product_id=?", today, third);
        assertEquals(List.of(third), stockIds(storeId, today), "sellable on the expiry date");
        assertEquals(List.of(), stockIds(storeId, today.plusDays(1)), "expired stock is not sellable");
        jdbc.update("UPDATE inventory_batch SET expiry_date=NULL WHERE product_id=?", third);
        jdbc.update("UPDATE product SET status='INACTIVE' WHERE product_id=?", third);
        assertEquals(List.of(), stockIds(storeId, today));
        jdbc.update("UPDATE product SET status='ACTIVE' WHERE product_id=?", third);
        jdbc.update("UPDATE inventory_batch SET remaining_quantity=0 WHERE product_id=?", third);
        assertEquals(List.of(), stockIds(storeId, today));
    }

    private List<Integer> stockIds(int store, LocalDate date) {
        return priorityRanking.rank(store, date, PrioritySectionRanking.Mode.STOCK_ONLY).stock().stream()
                .map(row -> row.productId()).toList();
    }

    @Test
    void aStockOnlyCampaignCanBeCreatedReadiedActivatedAndHidesProductsThatStopSelling() throws Exception {
        int store = store("Stock only store");
        String editor = token("MERCHANDISER", store);
        String owner = token("STORE_ADMIN", store);
        int low = stockProduct(store, "Lamp", "0.4");
        int high = stockProduct(store, "Keyboard", "0.9");
        String request = "{\"name\":\"Stock only\",\"source\":\"OPERATIONAL\",\"priorityMode\":\"STOCK_ONLY\"}";
        post("/api/campaigns/priority", owner, request).andExpect(status().isForbidden());
        JsonNode created = read(post("/api/campaigns/priority", editor, request).andExpect(status().isCreated()));
        assertEquals("STOCK_ONLY", created.path("priorityMode").asText());
        String layout = "/api/layouts/" + created.path("layoutAId").asLong();
        get(layout + "/priority-suggestions", editor).andExpect(status().isOk())
                .andExpect(jsonPath("$.stock[0].productId").value(high)).andExpect(jsonPath("$.expiry.length()").value(0));
        get(layout + "/priority-suggestions", foreignToken).andExpect(status().isNotFound());
        put(layout + "/placements", foreignToken, stockRequest(1, high)).andExpect(status().isNotFound());
        put(layout + "/placements", editor, stockRequest(1, products.get(0))).andExpect(status().is4xxClientError());

        JsonNode saved = read(put(layout + "/placements", editor, stockRequest(1, high, low)).andExpect(status().isOk()));
        assertTrue(saved.path("valid").asBoolean(), saved.path("validationErrors").toString());
        JsonNode evidence = saved.at("/placements/0/priorityEvidence");
        assertEquals("STOCK", evidence.path("source").asText());
        assertEquals("PRIORITY_SECTIONS_V2", evidence.path("policyVersion").asText());
        assertEquals(1, evidence.path("rankingPosition").asInt());
        assertEquals(0, new BigDecimal("0.9").compareTo(evidence.path("stockPriority").decimalValue()));
        assertEquals(10, evidence.path("sellableQuantity").asInt());
        post(layout + "/ready", editor, transition(saved)).andExpect(status().isOk());
        String campaign = campaignPath(created);
        JsonNode selected = read(put(campaign + "/decision", editor, "{\"expectedVersion\":1,\"decision\":\"KEEP_A\"}").andExpect(status().isOk()));
        JsonNode published = read(post(campaign + "/publish", editor, transition(selected)).andExpect(status().isOk()));

        jdbc.update("UPDATE inventory_batch SET remaining_quantity=0 WHERE product_id=?", high);
        post(campaign + "/activate", owner, transition(published)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("Product is not currently sellable")));
        jdbc.update("UPDATE inventory_batch SET remaining_quantity=10 WHERE product_id=?", high);
        jdbc.update("UPDATE product SET stock_priority=0 WHERE product_id=?", high);
        post(campaign + "/activate", owner, transition(published)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("Product is no longer on the Stock Priority list")));
        jdbc.update("UPDATE product SET stock_priority=0.9 WHERE product_id=?", high);
        post(campaign + "/activate", editor, transition(published)).andExpect(status().isForbidden());
        post(campaign + "/activate", owner, transition(published)).andExpect(status().isOk());

        assertEquals(List.of(high, low), publicZone(store, "STOCK"));
        jdbc.update("UPDATE inventory_batch SET remaining_quantity=0 WHERE product_id=?", high);
        assertEquals(List.of(low), publicZone(store, "STOCK"), "out of stock");
        jdbc.update("UPDATE product SET status='INACTIVE' WHERE product_id=?", low);
        assertEquals(List.of(), publicZone(store, "STOCK"), "inactive");
    }

    @Test
    void stockSectionWorksInBothLayoutsOfACombinedCampaignWithinItsLimits() throws Exception {
        JsonNode created = createPriorityAnalysisCampaign();
        var ids = new ArrayList<Integer>();
        for (int i = 1; i <= 9; i++) ids.add(stockProduct(storeId, "Stock " + i, "0.5"));
        int seasonal = products.get(1);
        assignSeason(seasonal, prioritySeason("Now", today, today, "0.7"));
        for (String role : List.of("A", "B")) {
            String layout = "/api/layouts/" + created.path("layout" + role + "Id").asLong();
            int[] nine = ids.stream().mapToInt(Integer::intValue).toArray();
            JsonNode over = read(put(layout + "/placements", merchantToken, stockRequest(1, nine)).andExpect(status().isOk()));
            assertTrue(over.path("validationErrors").toString().contains("STOCK exceeds configured placements capacity 8"));
            post(layout + "/ready", merchantToken, transition(over)).andExpect(status().isConflict());
            JsonNode blocks = read(put(layout + "/placements", merchantToken, placementRequest(over.path("version").asLong(),
                    new int[] {nine[0], nine[1]}, new String[] {"STOCK", "STOCK"}, new int[] {1, 2}, new int[] {1, 2}, new Long[2]))
                    .andExpect(status().isOk()));
            assertTrue(blocks.path("validationErrors").toString().contains("STOCK exceeds configured blocks capacity 1"));
            JsonNode mixed = read(put(layout + "/placements", merchantToken, placementRequest(blocks.path("version").asLong(),
                    new int[] {nine[0], seasonal}, new String[] {"STOCK", "SEASONAL"}, new int[] {1, 1}, new int[] {1, 1}, new Long[2]))
                    .andExpect(status().isOk()));
            assertTrue(mixed.path("valid").asBoolean(), mixed.path("validationErrors").toString());
            assertEquals(List.of("BASELINE", "EXPIRY", "SEASONAL", "STOCK"),
                    java.util.stream.IntStream.range(0, 4).mapToObj(i -> mixed.at("/sections/" + i + "/zone").asText()).toList());

            // A product that sells out after Mark ready blocks the choice of the layout.
            JsonNode ready = read(post(layout + "/ready", merchantToken, transition(mixed)).andExpect(status().isOk()));
            assertEquals("READY", ready.path("status").asText());
            jdbc.update("UPDATE inventory_batch SET remaining_quantity=0 WHERE product_id=?", nine[0]);
            put(campaignPath(created) + "/decision", merchantToken, "{\"expectedVersion\":" + campaign(created.path("campaignId").asLong()).path("version").asLong()
                    + ",\"decision\":\"" + ("A".equals(role) ? "KEEP_A" : "CHOOSE_B") + "\"}").andExpect(status().isConflict());
            jdbc.update("UPDATE inventory_batch SET remaining_quantity=10 WHERE product_id=?", nine[0]);

            // Only products of the Stock Priority list may enter the section.
            put(layout + "/placements", merchantToken, stockRequest(ready.path("version").asLong(), products.get(2)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error").value("A selected priority product is not eligible in its section on the reference date"));
        }
    }

    private int stockProduct(int store, String name, String priority) {
        jdbc.update("""
                INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status,stock_priority)
                VALUES (?,?,?,'each',FALSE,10,1,'ACTIVE',?)
                """, store, "S-" + UUID.randomUUID().toString().substring(0, 12), name, new BigDecimal(priority));
        int product = jdbc.queryForObject("SELECT MAX(product_id) FROM product WHERE store_id=?", Integer.class, store);
        jdbc.update("""
                INSERT INTO inventory_batch(product_id,batch_code,received_at,initial_quantity,remaining_quantity,status)
                VALUES (?,?,CURRENT_TIMESTAMP,10,10,'ACTIVE')
                """, product, "STOCK-" + product);
        return product;
    }

    private static String stockRequest(long version, int... ids) {
        String[] zones = new String[ids.length];
        java.util.Arrays.fill(zones, "STOCK");
        int[] blocks = new int[ids.length];
        java.util.Arrays.fill(blocks, 1);
        return placementRequest(version, ids, zones, blocks, java.util.stream.IntStream.rangeClosed(1, ids.length).toArray(), new Long[ids.length]);
    }

    private List<Integer> publicZone(int store, String zone) throws Exception {
        String slug = jdbc.queryForObject("SELECT slug FROM store WHERE store_id=?", String.class, store);
        JsonNode home = read(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/storefront/" + slug + "/home")).andExpect(status().isOk()));
        assertFalse(home.toString().toLowerCase().contains("stockpriority"));
        var result = new ArrayList<Integer>();
        for (JsonNode row : home.path("zones")) if (zone.equals(row.path("name").asText()))
            for (JsonNode block : row.path("placements")) for (JsonNode card : block.path("products")) result.add(card.path("productId").asInt());
        return result;
    }

    /** A layout saved under PRIORITY_SECTIONS_V1 opens, keeps its evidence and can be saved again. */
    @Test
    void aLayoutSavedUnderTheFirstPolicyVersionStillOpens() throws Exception {
        int product = products.get(0);
        jdbc.update("UPDATE inventory_batch SET expiry_date=?,push_day=? WHERE product_id=?", today.plusDays(1), today, product);
        JsonNode created = read(post("/api/campaigns/priority", merchantToken,
                "{\"name\":\"Older priority\",\"source\":\"OPERATIONAL\",\"priorityMode\":\"COMBINED\"}").andExpect(status().isCreated()));
        long layoutId = created.path("layoutAId").asLong();
        String layout = "/api/layouts/" + layoutId;
        JsonNode saved = read(put(layout + "/placements", merchantToken, placementRequest(1, new int[] {product}, new String[] {"EXPIRY"},
                new int[] {1}, new int[] {1}, new Long[] {null})).andExpect(status().isOk()));
        assertEquals("PRIORITY_SECTIONS_V2", saved.at("/placements/0/priorityEvidence/policyVersion").asText());
        rewritePolicyVersionAsV1(layoutId);
        JsonNode old = read(get(layout, merchantToken).andExpect(status().isOk()));
        assertEquals("PRIORITY_SECTIONS_V1", old.at("/placements/0/priorityEvidence/policyVersion").asText());
        long placement = old.at("/placements/0/placementId").asLong();
        JsonNode again = read(put(layout + "/placements", merchantToken, "{\"expectedVersion\":" + old.path("version").asLong()
                + ",\"placements\":[{\"placementId\":" + placement + ",\"productId\":" + product
                + ",\"zone\":\"EXPIRY\",\"blockNo\":1,\"position\":1,\"sourceRecommendationId\":null}]}").andExpect(status().isOk()));
        assertEquals("PRIORITY_SECTIONS_V1", again.at("/placements/0/priorityEvidence/policyVersion").asText());
    }

    private void rewritePolicyVersionAsV1(long layoutId) throws Exception {
        String stored = jdbc.queryForObject("""
                SELECT r.priority_evidence FROM storefront_layout_revision r JOIN storefront_layout l
                    ON l.layout_id=r.layout_id AND l.version=r.version WHERE r.layout_id=?
                """, String.class, layoutId);
        JsonNode node = json.readTree(stored);
        if (node.isTextual()) stored = node.asText(); // H2 keeps a bound string as a JSON string
        assertTrue(stored.contains("PRIORITY_SECTIONS_V2"));
        jdbc.update("UPDATE storefront_layout_revision SET priority_evidence=? WHERE layout_id=? AND version=(SELECT version FROM storefront_layout WHERE layout_id=?)",
                stored.replace("PRIORITY_SECTIONS_V2", "PRIORITY_SECTIONS_V1"), layoutId, layoutId);
    }

    private int prioritySeason(String name, LocalDate start, LocalDate end, String weight) {
        jdbc.update("""
                INSERT INTO season(store_id,name,start_date,end_date,weight,created_by,updated_by)
                VALUES (?,?,?,?,?,?,?)
                """, storeId, name, start, end, new BigDecimal(weight), merchantUserId, merchantUserId);
        return jdbc.queryForObject("SELECT season_id FROM season WHERE store_id=? AND name=?", Integer.class, storeId, name);
    }

    private void assignSeason(int productId, int seasonId) {
        jdbc.update("INSERT INTO product_season(store_id,season_id,product_id,assigned_by) VALUES (?,?,?,?)",
                storeId, seasonId, productId, merchantUserId);
    }

    @Test
    void operationalCampaignHasAnEditableAAndNoAnalysisRecords() throws Exception {
        int cold = store("Operational campaign store");
        String editor = token("MERCHANDISER", cold);
        String owner = token("STORE_ADMIN", cold);
        jdbc.update("""
                INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status)
                VALUES (?,'COLD-CAMPAIGN','Operational product','each',TRUE,10,1,'ACTIVE')
                """, cold);
        int product = jdbc.queryForObject("SELECT product_id FROM product WHERE store_id=?", Integer.class, cold);
        jdbc.update("""
                INSERT INTO inventory_batch(product_id,batch_code,received_at,expiry_date,push_day,initial_quantity,remaining_quantity,status)
                VALUES (?,'OPERATIONAL-BATCH',CURRENT_TIMESTAMP,?,?,10,10,'ACTIVE')
                """, product, today.plusDays(1), today);
        String request = "{\"name\":\"Operational priority campaign\",\"source\":\"OPERATIONAL\",\"priorityMode\":\"EXPIRY_ONLY\"}";
        post("/api/campaigns/priority", owner, request).andExpect(status().isForbidden());
        JsonNode created = read(post("/api/campaigns/priority", editor, request).andExpect(status().isCreated()));
        assertEquals("OPERATIONAL", created.path("source").asText());
        assertTrue(created.get("snapshotId").isNull());
        assertTrue(created.get("miningRunId").isNull());
        assertTrue(created.get("layoutBId").isNull());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM utility_snapshot WHERE store_id=?", Integer.class, cold));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM mining_run WHERE store_id=?", Integer.class, cold));

        long layoutId = created.path("layoutAId").asLong();
        long campaignId = created.path("campaignId").asLong();
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM campaign WHERE campaign_id=? AND personalisation_enabled AND buy_again_enabled", Integer.class, campaignId));
        String layout = "/api/layouts/" + layoutId;
        String campaign = "/api/campaigns/" + campaignId;
        get(layout + "/priority-suggestions", editor).andExpect(status().isOk())
                .andExpect(jsonPath("$.expiry[0].productId").value(product));
        get(layout + "/priority-suggestions", foreignToken).andExpect(status().isNotFound());
        JsonNode saved = read(put(layout + "/placements", editor,
                placementRequest(1, new int[] {product}, new String[] {"EXPIRY"}, new int[] {1},
                        new int[] {1}, new Long[] {null})).andExpect(status().isOk()));
        assertTrue(saved.path("valid").asBoolean());
        assertEquals("PRIORITY_SECTIONS_V2", saved.at("/placements/0/priorityEvidence/policyVersion").asText());
        JsonNode ready = read(post(layout + "/ready", editor, "{\"expectedVersion\":2}").andExpect(status().isOk()));
        assertEquals("READY", ready.path("status").asText());
        JsonNode selected = read(put(campaign + "/decision", editor,
                "{\"expectedVersion\":1,\"decision\":\"KEEP_A\"}").andExpect(status().isOk()));
        JsonNode published = read(post(campaign + "/publish", editor,
                "{\"expectedVersion\":" + selected.path("version").asLong() + "}").andExpect(status().isOk()));
        post(campaign + "/activate", owner,
                "{\"expectedVersion\":" + published.path("version").asLong() + "}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void priorityLayoutsSaveOverCapacityDraftsButCannotEnterReadyUntilCorrected() throws Exception {
        JsonNode created = createPriorityAnalysisCampaign();
        String policyPath = "/api/system/layouts/capacity-policy";
        String system = token("SYSTEM_ADMIN", null);
        JsonNode original = read(get(policyPath, system).andExpect(status().isOk()));
        JsonNode lowered = setPriorityCapacity(system, original, 1, 1);
        try {
            for (String role : List.of("A", "B")) {
                String layoutPath = "/api/layouts/" + created.path("layout" + role + "Id").asLong();
                JsonNode saved = savePromotions(layoutPath, 1, products.get(0), products.get(1));
                assertEquals("DRAFT", saved.path("status").asText());
                assertFalse(saved.path("valid").asBoolean());
                assertEquals(2, saved.path("placements").size());
                assertTrue(saved.path("validationErrors").toString().contains("total placement capacity 1"));
                assertTrue(saved.path("validationErrors").toString().contains("PROMOTION exceeds configured placements capacity 1"));
                post(layoutPath + "/ready", merchantToken, transition(saved))
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("total placement capacity 1")));
                JsonNode corrected = savePromotions(layoutPath, saved.path("version").asLong(), products.get(0));
                assertTrue(corrected.path("valid").asBoolean());
                post(layoutPath + "/ready", merchantToken, transition(corrected))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY"));
            }
        } finally {
            restorePriorityCapacity(system, original, lowered);
        }
    }

    @Test
    void priorityLifecycleUsesLatestCapacityAndLeavesActiveStorefrontAndHistoryUnchangedOnFailure() throws Exception {
        JsonNode previous = createPriorityAnalysisCampaign();
        JsonNode current = createPriorityAnalysisCampaign();
        JsonNode pending = createPriorityAnalysisCampaign();
        String previousPath = campaignPath(previous);
        String currentPath = campaignPath(current);
        String pendingPath = campaignPath(pending);
        String previousB = "/api/layouts/" + previous.path("layoutBId").asLong();
        JsonNode previousBSaved = savePromotions(previousB, 1, products.get(2));
        post(previousB + "/ready", merchantToken, transition(previousBSaved)).andExpect(status().isOk());
        JsonNode previousSelected = selectReadyPriorityLayout(previous, "A", products.get(0), products.get(1));
        LocalDate evaluationDay = trainingDay.plusDays(1);
        transaction(evaluationDay, List.of(products.get(0)), new String[] {"10.00"}, new String[] {"2.00"});
        JsonNode report = read(post(previousPath + "/simulations", merchantToken,
                simulationRequest(previousSelected.path("version").asLong(), 2, 2, evaluationDay, evaluationDay))
                .andExpect(status().isCreated()));
        String reportPath = "/api/campaign-reports/" + report.path("reportId").asLong();
        selectReadyPriorityLayout(current, "B", products.get(2));
        selectReadyPriorityLayout(pending, "B", products.get(0), products.get(1));
        JsonNode previousPublished = read(post(previousPath + "/publish", merchantToken, transition(campaign(previous.path("campaignId").asLong())))
                .andExpect(status().isOk()));
        post(previousPath + "/activate", adminToken, transition(previousPublished)).andExpect(status().isOk());
        JsonNode currentPublished = read(post(currentPath + "/publish", merchantToken, transition(campaign(current.path("campaignId").asLong())))
                .andExpect(status().isOk()));
        JsonNode pendingSelected = campaign(pending.path("campaignId").asLong());
        String system = token("SYSTEM_ADMIN", null);
        JsonNode original = read(get("/api/system/layouts/capacity-policy", system).andExpect(status().isOk()));
        JsonNode revisionRows = storedLayoutRevisions();
        JsonNode historyRows = storedCampaignHistory();
        String storefront = "/api/storefront/" + jdbc.queryForObject("SELECT slug FROM store WHERE store_id=?", String.class, storeId) + "/home";
        JsonNode beforeReduction = read(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(storefront)).andExpect(status().isOk()));
        JsonNode lowered = setPriorityCapacity(system, original, 1, 1);
        JsonNode firstActive = read(get("/api/storefront/active-layout", adminToken).andExpect(status().isOk()));
        try {
            post(pendingPath + "/publish", merchantToken, transition(pendingSelected))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("total placement capacity 1")));
            assertEquals(beforeReduction, read(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(storefront)).andExpect(status().isOk())));
            assertEquals(previous.path("campaignId").asLong(), firstActive.at("/campaign/campaignId").asLong());
            assertEquals(revisionRows, storedLayoutRevisions());
            assertEquals(report, read(get(reportPath, merchantToken).andExpect(status().isOk())));
            assertEquals(historyRows, storedCampaignHistory());
        } finally {
            restorePriorityCapacity(system, original, lowered);
        }

        JsonNode pendingPublished = read(post(pendingPath + "/publish", merchantToken, transition(pendingSelected))
                .andExpect(status().isOk()));
        JsonNode currentActive = read(post(currentPath + "/activate", adminToken, transition(currentPublished))
                .andExpect(status().isOk()));
        JsonNode currentStorefront = read(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(storefront)).andExpect(status().isOk()));
        JsonNode currentHistory = storedCampaignHistory();
        JsonNode lastPolicy = read(get("/api/system/layouts/capacity-policy", system).andExpect(status().isOk()));
        JsonNode reducedAgain = setPriorityCapacity(system, lastPolicy, 1, 1);
        try {
            post(pendingPath + "/activate", adminToken, transition(pendingPublished))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("total placement capacity 1")));
            post(currentPath + "/rollback", adminToken, transition(currentActive))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("total placement capacity 1")));
            assertEquals(currentStorefront, read(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(storefront)).andExpect(status().isOk())));
            assertEquals(current.path("campaignId").asLong(),
                    read(get("/api/storefront/active-layout", adminToken).andExpect(status().isOk())).at("/campaign/campaignId").asLong());
            assertEquals("PUBLISHED", campaign(pending.path("campaignId").asLong()).path("status").asText());
            assertEquals(revisionRows, storedLayoutRevisions());
            assertEquals(report, read(get(reportPath, merchantToken).andExpect(status().isOk())));
            assertEquals(currentHistory, storedCampaignHistory());
        } finally {
            restorePriorityCapacity(system, lastPolicy, reducedAgain);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {7, 12})
    void rollbackKeepsFrozenPromotionAfterLivePriceAndCostChangeAcrossStorefrontCartAndCheckout(int currentPrice) throws Exception {
        int product = products.get(0);
        int alternative = products.get(1);
        int expired = products.get(2);
        jdbc.update("UPDATE product SET cost_price=9 WHERE store_id=? AND product_id=?", storeId, product);
        JsonNode prior = createPriorityAnalysisCampaign();
        String priorPath = campaignPath(prior);
        long layoutA = prior.path("layoutAId").asLong();
        long layoutB = prior.path("layoutBId").asLong();
        savePromotions("/api/layouts/" + layoutB, 1, alternative);
        selectReadyPriorityLayout(prior, "A", product, expired);
        JsonNode frozenOffer = createProductPromotion(prior.path("campaignId").asLong(), layoutA, product, "20.00");
        createProductPromotion(prior.path("campaignId").asLong(), layoutB, alternative, "50.00");
        Instant now = Instant.now();
        post(priorPath + "/promotions", merchantToken, json.writeValueAsString(java.util.Map.of(
                "type", "PRODUCT", "productId", expired, "layoutId", layoutA, "blockNo", 2,
                "discountType", "PERCENT", "discountValue", 15, "startsAt", now.minusSeconds(120).toString(),
                "endsAt", now.minusSeconds(60).toString(), "allowBelowCost", false)))
                .andExpect(status().isCreated());
        JsonNode published = read(post(priorPath + "/publish", merchantToken, transition(campaign(prior.path("campaignId").asLong())))
                .andExpect(status().isOk()));
        post(priorPath + "/activate", adminToken, json.writeValueAsString(java.util.Map.of(
                "expectedVersion", published.path("version").asLong(), "confirmBelowCost", true)))
                .andExpect(status().isOk());
        String frozenPath = priorPath + "/promotions/" + frozenOffer.path("promotionId").asLong();
        JsonNode frozen = read(get(frozenPath, adminToken).andExpect(status().isOk()));
        assertEquals(9, frozen.path("referenceCost").asInt());
        assertEquals(10, frozen.path("referencePrice").asInt());
        assertEquals(8, frozen.path("finalPrice").asInt());
        assertEquals(adminUserId, frozen.path("approvedBy").asInt());

        JsonNode replacement = createPriorityAnalysisCampaign();
        String replacementPath = campaignPath(replacement);
        JsonNode replacementSelected = selectReadyPriorityLayout(replacement, "A", alternative);
        JsonNode replacementPublished = read(post(replacementPath + "/publish", merchantToken, transition(replacementSelected))
                .andExpect(status().isOk()));
        JsonNode activeReplacement = read(post(replacementPath + "/activate", adminToken, transition(replacementPublished))
                .andExpect(status().isOk()));
        put("/api/products/" + product, adminToken, """
                {"name":"Layout product 1","categoryId":null,"unit":"each","requiresExpiry":false,
                 "sellingPrice":%d,"costPrice":%d,"status":"ACTIVE","confirmSimilarName":true}
                """.formatted(currentPrice, currentPrice - 1)).andExpect(status().isOk());

        post(replacementPath + "/rollback", adminToken, transition(activeReplacement))
                .andExpect(status().isOk()).andExpect(jsonPath("$.campaign.campaignId").value(prior.path("campaignId").asLong()));
        assertEquals(frozen, read(get(frozenPath, adminToken).andExpect(status().isOk())));
        String slug = jdbc.queryForObject("SELECT slug FROM store WHERE store_id=?", String.class, storeId);
        String storefront = "/api/storefront/" + slug;
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(storefront + "/products/" + product))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sellingPrice").value(currentPrice))
                .andExpect(jsonPath("$.promotion.promotionalPrice").value(8));
        for (int excluded : List.of(alternative, expired)) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(storefront + "/products/" + excluded))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.promotion").doesNotExist());
        }
        String customer = token("END_CUSTOMER", null);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(storefront + "/cart/items")
                .header("Authorization", bearer(customer)).header("If-Match", "\"0\"")
                .contentType(MediaType.APPLICATION_JSON).content("{\"productId\":" + product + ",\"quantity\":2}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.subtotal").value(16));
        JsonNode quote = read(post(storefront + "/checkout/quotes", customer, "{}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.totalAmount").value(16)));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(storefront + "/checkout/orders")
                .header("Authorization", bearer(customer)).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(OrderFixture.body(quote.path("quoteId").asLong())))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.totalAmount").value(16));
    }

    private JsonNode storedLayoutRevisions() {
        return json.valueToTree(jdbc.queryForList("""
                SELECT * FROM storefront_layout_revision WHERE store_id=? ORDER BY layout_id,version
                """, storeId));
    }

    private JsonNode storedCampaignHistory() {
        return json.valueToTree(jdbc.queryForList("""
                SELECT * FROM campaign_history WHERE store_id=? ORDER BY history_id
                """, storeId));
    }

    private JsonNode createPriorityAnalysisCampaign() throws Exception {
        return read(post("/api/campaigns/priority", merchantToken, json.writeValueAsString(java.util.Map.of(
                "name", "Priority " + UUID.randomUUID(), "source", "ANALYSIS", "priorityMode", "COMBINED",
                "miningRunId", runId, "recommendationIds", List.of()))).andExpect(status().isCreated()));
    }

    private JsonNode savePromotions(String layoutPath, long version, int... ids) throws Exception {
        String[] zones = new String[ids.length];
        java.util.Arrays.fill(zones, "PROMOTION");
        int[] positions = java.util.stream.IntStream.rangeClosed(1, ids.length).toArray();
        return read(put(layoutPath + "/placements", merchantToken,
                placementRequest(version, ids, zones, positions, positions, new Long[ids.length]))
                .andExpect(status().isOk()));
    }

    private JsonNode selectReadyPriorityLayout(JsonNode campaign, String role, int... ids) throws Exception {
        String layoutPath = "/api/layouts/" + campaign.path("layout" + role + "Id").asLong();
        JsonNode saved = savePromotions(layoutPath, 1, ids);
        post(layoutPath + "/ready", merchantToken, transition(saved)).andExpect(status().isOk());
        return read(put(campaignPath(campaign) + "/decision", merchantToken,
                "{\"expectedVersion\":" + campaign.path("version").asLong()
                        + ",\"decision\":\"" + ("A".equals(role) ? "KEEP_A" : "CHOOSE_B") + "\"}").andExpect(status().isOk()));
    }

    private JsonNode setPriorityCapacity(String system, JsonNode previous, int total, int promotions) throws Exception {
        var sections = ((com.fasterxml.jackson.databind.node.ObjectNode) previous.get("sections")).deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) sections.get("PROMOTION")).put("maxPlacements", promotions);
        return replacePriorityCapacity(system, previous.path("version").asLong(), total, sections);
    }

    private void restorePriorityCapacity(String system, JsonNode original, JsonNode lowered) throws Exception {
        replacePriorityCapacity(system, lowered.path("version").asLong(), original.path("totalPlacements").asInt(),
                original.get("sections"));
    }

    private JsonNode replacePriorityCapacity(String system, long expectedVersion, int total, JsonNode sections) throws Exception {
        return read(put("/api/system/layouts/capacity-policy", system, json.writeValueAsString(java.util.Map.of(
                "expectedVersion", expectedVersion, "totalPlacements", total, "sections", sections)))
                .andExpect(status().isOk()));
    }

    private static String campaignPath(JsonNode campaign) {
        return "/api/campaigns/" + campaign.path("campaignId").asLong();
    }

    private static String transition(JsonNode row) {
        return "{\"expectedVersion\":" + row.path("version").asLong() + "}";
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"BUNDLE,bundle", "FBT,group", "CROSS_SELL,group"})
    void oneProductBlockSavesButCannotEnterLifecycleAndDoesNotBlockLayoutA(String zone, String noun) throws Exception {
        JsonNode created = createCampaign(List.of());
        long campaignId = created.path("campaignId").asLong();
        long layoutB = created.path("layoutBId").asLong();
        long layoutA = created.path("layoutAId").asLong();
        String layout = "/api/layouts/" + layoutB;
        String campaign = "/api/campaigns/" + campaignId;
        String singleton = json.writeValueAsString(java.util.Map.of("expectedVersion", 1, "placements",
                List.of(java.util.Map.of("productId", products.get(0), "zone", zone, "blockNo", 1, "position", 1))));
        String error = zone + " block 1: A " + noun + " must contain at least two different products. Add another product to this block or remove the block.";
        put(layout + "/placements", merchantToken, singleton).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.placements.length()").value(1));
        get(layout + "/preview", merchantToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.validationErrors[0]").value(error));
        post(layout + "/ready", merchantToken, "{\"expectedVersion\":2}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("Layout B validation failed: " + error));
        jdbc.update("UPDATE storefront_layout SET status='READY' WHERE layout_id=?", layoutB);
        jdbc.update("UPDATE campaign SET decision='CHOOSE_B',selected_layout_id=? WHERE campaign_id=?", layoutB, campaignId);
        long version = campaign(campaignId).path("version").asLong();
        String changes = "{\"expectedVersion\":" + version + "}";
        post(campaign + "/publish", merchantToken, changes).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Layout B validation failed: " + error));
        jdbc.update("UPDATE campaign SET status='PUBLISHED' WHERE campaign_id=?", campaignId);
        post(campaign + "/activate", adminToken, changes).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Layout B validation failed: " + error));
        jdbc.update("UPDATE campaign SET selected_layout_id=?,decision='KEEP_A' WHERE campaign_id=?", layoutA, campaignId);
        post(campaign + "/activate", adminToken, changes).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void duplicateBundlesSaveForCorrectionButBlockReadinessPublicationAndActivation() throws Exception {
        int a = products.get(0), b = products.get(1);
        JsonNode created = createCampaign(List.of());
        long layoutId = created.path("layoutBId").asLong();
        long campaignId = created.path("campaignId").asLong();
        String layout = "/api/layouts/" + layoutId;
        String campaign = "/api/campaigns/" + campaignId;
        String error = "Bundle Block 2: A bundle with the same products already exists in Bundle Block 1.";
        JsonNode saved = read(put(layout + "/placements", merchantToken, placementRequest(1,
                new int[] {a, b, b, a}, new String[] {"BUNDLE", "BUNDLE", "BUNDLE", "BUNDLE"},
                new int[] {1, 1, 2, 2}, new int[] {1, 2, 3, 4}, new Long[4]))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.validationErrors[0]").value(error)));
        for (JsonNode row : saved.path("placements")) {
            assertTrue(row.path("valid").asBoolean(), "group conflicts do not invalidate individual placements");
        }
        assertEquals(saved.path("placements"), read(get(layout, merchantToken)
                .andExpect(status().isOk())).path("placements"));
        get(layout + "/preview", merchantToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.validationErrors[0]").value(error));
        get(layout + "/preview", foreignToken).andExpect(status().isNotFound());
        post(layout + "/ready", adminToken, "{\"expectedVersion\":2}").andExpect(status().isForbidden());
        post(layout + "/ready", merchantToken, "{\"expectedVersion\":2}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Layout B validation failed: " + error));

        // A legacy selected revision can already be READY or PUBLISHED under the previous rules.
        jdbc.update("UPDATE storefront_layout SET status='READY' WHERE layout_id=?", layoutId);
        jdbc.update("UPDATE campaign SET decision='CHOOSE_B',selected_layout_id=? WHERE campaign_id=?", layoutId, campaignId);
        long version = campaign(campaignId).path("version").asLong();
        String transition = "{\"expectedVersion\":" + version + "}";
        post(campaign + "/publish", merchantToken, transition).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Layout B validation failed: " + error));
        jdbc.update("UPDATE campaign SET status='PUBLISHED' WHERE campaign_id=?", campaignId);
        post(campaign + "/activate", adminToken, transition).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Layout B validation failed: " + error));
    }

    @Test
    void duplicateFbtUsesCompleteSavedMembershipAcrossDifferentSourcesAndRejectsAutomaticInsertion() throws Exception {
        int a = products.get(0), b = products.get(1), c = products.get(2);
        long first = recommendation(RecType.FBT, List.of(a, b), ReviewStatus.APPROVED, true);
        long otherSource = recommendation(RecType.FBT, List.of(a, b), ReviewStatus.APPROVED, true);
        long bundle = recommendation(RecType.BUNDLE, List.of(a, b), ReviewStatus.APPROVED, true);
        String error = "FBT Block 2: A group with the same products already exists in FBT Block 1.";
        post("/api/campaigns", merchantToken, json.writeValueAsString(java.util.Map.of(
                "name", "Duplicate FBT", "miningRunId", runId, "recommendationIds", List.of(first, otherSource))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value(error));
        JsonNode created = createCampaign(List.of(bundle, first));
        String layout = "/api/layouts/" + created.path("layoutBId").asLong();
        get(layout + "/preview", merchantToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.sections[7].zone").value("FBT"))
                .andExpect(jsonPath("$.sections[7].blocks.length()").value(1))
                .andExpect(jsonPath("$.sections[7].blocks[0].blockNo").value(1))
                .andExpect(jsonPath("$.sections[7].blocks[0].products.length()").value(2))
                .andExpect(jsonPath("$.sections[7].blocks[0].products[0].productId").value(a))
                .andExpect(jsonPath("$.sections[7].blocks[0].products[1].productId").value(b));
        get("/api/layouts/" + created.path("layoutAId").asLong() + "/preview", merchantToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sections[7].blocks").isEmpty())
                .andExpect(jsonPath("$.sections[5].blocks").isEmpty());
        put(layout + "/placements", merchantToken, placements(1, bundle, first, otherSource))
                .andExpect(status().isOk()).andExpect(jsonPath("$.validationErrors[0]").value(error));
        post(layout + "/ready", merchantToken, "{\"expectedVersion\":2}").andExpect(status().isConflict());
        put(layout + "/placements", merchantToken, placementRequest(2,
                new int[] {a, b, a, b, a, c, a, a},
                new String[] {"BUNDLE", "BUNDLE", "FBT", "FBT", "FBT", "FBT", "PROMOTION", "PROMOTION"},
                new int[] {1, 1, 1, 1, 2, 2, 1, 2}, new int[] {1, 2, 1, 2, 3, 4, 1, 2},
                new Long[] {bundle, bundle, first, first, otherSource, null, null, null}))
                .andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(true));
        post(layout + "/ready", merchantToken, "{\"expectedVersion\":3}").andExpect(status().isOk());
    }

    @Test
    void crossSellDistinguishesAnchorsAndChecksTargetsIndependentlyOfAnchorsAsPlacements() throws Exception {
        int a = products.get(0), b = products.get(1);
        long aToB = recommendation(RecType.CROSS_SELL, List.of(a, b), ReviewStatus.APPROVED, true);
        long bToA = recommendation(RecType.CROSS_SELL, List.of(b, a), ReviewStatus.APPROVED, true);
        long otherAToB = recommendation(RecType.CROSS_SELL, List.of(a, b), ReviewStatus.APPROVED, true);
        JsonNode created = createCampaign(List.of(aToB, bToA));
        String layout = "/api/layouts/" + created.path("layoutBId").asLong();
        get(layout + "/preview", merchantToken).andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.placements[0].anchorProductId").value(a))
                .andExpect(jsonPath("$.placements[2].anchorProductId").value(b));
        get("/api/layouts/recommendations?miningRunId=" + runId, merchantToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].anchorProductId").value(a))
                .andExpect(jsonPath("$.items[1].anchorProductId").value(b));
        put(layout + "/placements", merchantToken, placementRequest(1,
                new int[] {a, b, b}, new String[] {"CROSS_SELL", "CROSS_SELL", "CROSS_SELL"},
                new int[] {1, 1, 2}, new int[] {1, 2, 3}, new Long[] {aToB, aToB, otherAToB}))
                .andExpect(status().isOk()).andExpect(jsonPath("$.validationErrors").value(org.hamcrest.Matchers.contains(
                        "CROSS_SELL block 2: A group must contain at least two different products. Add another product to this block or remove the block.",
                        "Cross-sell Block 2: A group with the same products already exists in Cross-sell Block 1.")));
        put(layout + "/placements", merchantToken, placementRequest(2,
                new int[] {a, b, b, a, a, b},
                new String[] {"CROSS_SELL", "CROSS_SELL", "CROSS_SELL", "CROSS_SELL", "CROSS_SELL", "CROSS_SELL"},
                new int[] {1, 1, 2, 2, 3, 3}, new int[] {1, 2, 3, 4, 5, 6},
                new Long[] {aToB, aToB, null, null, aToB, bToA}))
                .andExpect(status().isOk()).andExpect(jsonPath("$.validationErrors[0]").value(
                        "Cross-sell Block 3: A group with the same products already exists in Cross-sell Block 2."));
    }

    @Test
    void baselineUsesTransactionFrequencyThenProductIdForTies() throws Exception {
        JsonNode created = createCampaign(List.of());
        JsonNode baseline = read(get("/api/layouts/" + created.path("layoutAId").asLong(), merchantToken)
                .andExpect(status().isOk()));
        assertEquals(products.get(1), baseline.path("placements").get(0).path("productId").asInt());
        assertEquals("A", baseline.path("role").asText());
        assertEquals("READY", baseline.path("status").asText());
        assertEquals(List.of(products.get(1), products.get(0), products.get(2)),
                java.util.stream.StreamSupport.stream(baseline.path("placements").spliterator(), false)
                        .map(item -> item.path("productId").asInt()).toList());
    }

    @Test
    void storeIsolationRolesAndReadOnlyBaselineAreEnforced() throws Exception {
        long campaign = createCampaign(List.of()).path("campaignId").asLong();
        long layoutA = campaign(campaign).path("layoutAId").asLong();

        get("/api/layouts/" + layoutA, merchantToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("A"))
                .andExpect(jsonPath("$.valid").value(true));
        put("/api/layouts/" + layoutA + "/placements", merchantToken,
                "{\"expectedVersion\":1,\"placements\":[]}").andExpect(status().isConflict());
        get("/api/layouts/" + layoutA, foreignToken).andExpect(status().isNotFound());
        get("/api/campaigns/" + campaign, foreignToken).andExpect(status().isNotFound());
        get("/api/campaigns", token("END_CUSTOMER", null)).andExpect(status().isForbidden());
        get("/api/layouts/policy", merchantToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.capacityPolicy").value("UNCONFIGURED_LIMITS_ARE_UNBOUNDED"))
                .andExpect(jsonPath("$.zones[0].zone").value("BASELINE"))
                .andExpect(jsonPath("$.zones[0].maxBlocks").value(77))
                .andExpect(jsonPath("$.zones[0].maxProducts").value(77));
        post("/api/campaigns", adminToken,
                "{\"name\":\"denied\",\"miningRunId\":" + runId + ",\"recommendationIds\":[]}")
                .andExpect(status().isForbidden());
    }

    @Test
    void lifecycleRejectsInvalidTransitionsAndWithdrawalClearsDecision() throws Exception {
        JsonNode created = createCampaign(List.of());
        long campaignId = created.path("campaignId").asLong();
        long layoutB = created.path("layoutBId").asLong();
        post("/api/campaigns/" + campaignId + "/publish", merchantToken, "{\"expectedVersion\":1}")
                .andExpect(status().isConflict());
        post("/api/campaigns/" + campaignId + "/activate", adminToken, "{\"expectedVersion\":1}")
                .andExpect(status().isConflict());
        post("/api/campaigns/" + campaignId + "/end", adminToken, "{\"expectedVersion\":1}")
                .andExpect(status().isConflict());
        post("/api/campaigns/" + campaignId + "/withdraw", merchantToken, "{\"expectedVersion\":1}")
                .andExpect(status().isConflict());
        put("/api/layouts/" + layoutB + "/placements", adminToken, placements(1))
                .andExpect(status().isForbidden());

        JsonNode decision = read(put("/api/campaigns/" + campaignId + "/decision", merchantToken,
                "{\"expectedVersion\":1,\"decision\":\"KEEP_A\"}").andExpect(status().isOk()));
        JsonNode published = read(post("/api/campaigns/" + campaignId + "/publish", merchantToken,
                "{\"expectedVersion\":" + decision.path("version").asLong() + "}")
                .andExpect(status().isOk()));
        JsonNode withdrawn = read(post("/api/campaigns/" + campaignId + "/withdraw", merchantToken,
                "{\"expectedVersion\":" + published.path("version").asLong() + "}")
                .andExpect(status().isOk()));
        assertEquals("DRAFT", withdrawn.path("status").asText());
        assertTrue(withdrawn.path("decision").isNull());
        assertTrue(withdrawn.path("selectedLayoutId").isNull());
        post("/api/campaigns/" + campaignId + "/publish", merchantToken,
                "{\"expectedVersion\":" + withdrawn.path("version").asLong() + "}")
                .andExpect(status().isConflict());
    }

    @Test
    void storeAdminRejectsWithTrimmedFeedbackBoundToThePublishedVersionAndLayout() throws Exception {
        JsonNode published = publishKeepA();
        long campaignId = published.path("campaignId").asLong();
        long version = published.path("version").asLong();
        long selectedLayout = published.path("selectedLayoutId").asLong();
        String path = "/api/campaigns/" + campaignId;

        JsonNode draft = read(post(path + "/reject", adminToken,
                rejectionRequest(version, "  Cần xem lại bố cục.  ")).andExpect(status().isOk()));
        assertEquals("DRAFT", draft.path("status").asText());
        assertEquals(version + 1, draft.path("version").asLong());
        assertTrue(draft.path("decision").isNull());
        assertTrue(draft.path("selectedLayoutId").isNull());
        assertTrue(draft.path("decisionReportId").isNull());
        post(path + "/activate", adminToken, "{\"expectedVersion\":" + (version + 1) + "}")
                .andExpect(status().isConflict());

        JsonNode history = read(get(path + "/rejections", merchantToken).andExpect(status().isOk()));
        assertEquals(1, history.size());
        JsonNode entry = history.get(0);
        assertTrue(entry.path("historyId").asLong() > 0);
        assertEquals(campaignId, entry.path("campaignId").asLong());
        assertEquals(version, entry.path("campaignVersion").asLong());
        assertEquals(selectedLayout, entry.path("layoutId").asLong());
        assertEquals(1, entry.path("layoutVersion").asLong());
        assertEquals(adminUserId, entry.path("actorId").asInt());
        assertEquals("STORE_ADMIN", entry.path("actorRole").asText());
        assertEquals("Cần xem lại bố cục.", entry.path("feedback").asText());
        assertEquals("PUBLISHED", entry.path("previousStatus").asText());
        assertEquals("DRAFT", entry.path("newStatus").asText());
        assertNotNull(Instant.parse(entry.path("occurredAt").asText()));
        assertEquals(history, read(get(path + "/rejections", adminToken).andExpect(status().isOk())));
    }

    @Test
    void rejectionRequiresValidFeedbackAndLeavesCampaignAndHistoryIntactOnFailure() throws Exception {
        JsonNode published = publishKeepA();
        String path = "/api/campaigns/" + published.path("campaignId").asLong();
        long version = published.path("version").asLong();

        String versionOnly = "{\"expectedVersion\":" + version + "}";
        for (String body : List.of(versionOnly, "{\"expectedVersion\":" + version + ",\"feedback\":null}",
                "{\"expectedVersion\":" + version + ",\"feedback\":12345}",
                "{\"expectedVersion\":" + version + ",\"feedback\":\"Valid feedback\",\"storeId\":1}",
                "{\"feedback\":\"Valid feedback\"}",
                "{\"expectedVersion\":\"" + version + "\",\"feedback\":\"Valid feedback\"}",
                rejectionRequest(version, ""), rejectionRequest(version, " \t\n\u00a0"),
                rejectionRequest(version, "  abcd  "), rejectionRequest(version, "x".repeat(1001)))) {
            post(path + "/reject", adminToken, body).andExpect(status().isBadRequest());
        }

        post(path + "/reject", adminToken, rejectionRequest(version - 1, "Valid feedback"))
                .andExpect(status().isConflict());
        assertEquals(published, read(get(path, adminToken).andExpect(status().isOk())));
        assertEquals(0, read(get(path + "/rejections", merchantToken).andExpect(status().isOk())).size());

        String maximum = "x".repeat(1000);
        post(path + "/reject", adminToken, rejectionRequest(version, "  " + maximum + "  "))
                .andExpect(status().isOk());
        post(path + "/reject", adminToken, rejectionRequest(version, "Valid feedback"))
                .andExpect(status().isConflict());
        JsonNode history = read(get(path + "/rejections", merchantToken).andExpect(status().isOk()));
        assertEquals(1, history.size());
        assertEquals(maximum, history.get(0).path("feedback").asText());
    }

    @Test
    void campaignRejectionAndHistoryEnforceRoleAndStoreScope() throws Exception {
        JsonNode published = publishKeepA();
        String path = "/api/campaigns/" + published.path("campaignId").asLong();
        String body = rejectionRequest(published.path("version").asLong(), "Valid feedback");
        String customer = token("END_CUSTOMER", null);
        String systemAdmin = token("SYSTEM_ADMIN", null);
        String foreignAdmin = token("STORE_ADMIN", foreignStoreId);

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path + "/reject")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path + "/rejections"))
                .andExpect(status().isUnauthorized());
        for (String forbidden : List.of(merchantToken, customer, systemAdmin)) {
            post(path + "/reject", forbidden, body).andExpect(status().isForbidden());
        }
        for (String forbidden : List.of(customer, systemAdmin)) {
            get(path + "/rejections", forbidden).andExpect(status().isForbidden());
        }
        post(path + "/reject", foreignAdmin, body).andExpect(status().isNotFound());
        get(path + "/rejections", foreignAdmin).andExpect(status().isNotFound());
        get(path + "/rejections", foreignToken).andExpect(status().isNotFound());
        assertEquals(published, read(get(path, adminToken).andExpect(status().isOk())));
        assertEquals(0, read(get(path + "/rejections", adminToken).andExpect(status().isOk())).size());
    }

    @Test
    void onlyPublishedCampaignsCanBeRejectedAndWithdrawalIsNotRejection() throws Exception {
        JsonNode draft = createCampaign(List.of());
        String draftPath = "/api/campaigns/" + draft.path("campaignId").asLong();
        post(draftPath + "/reject", adminToken, rejectionRequest(draft.path("version").asLong(), "Valid feedback"))
                .andExpect(status().isConflict());

        JsonNode published = publishKeepA();
        String path = "/api/campaigns/" + published.path("campaignId").asLong();
        JsonNode active = read(post(path + "/activate", adminToken,
                "{\"expectedVersion\":" + published.path("version").asLong() + "}").andExpect(status().isOk()));
        long activeVersion = active.path("version").asLong();
        post(path + "/reject", adminToken, rejectionRequest(activeVersion, "Valid feedback"))
                .andExpect(status().isConflict());
        JsonNode ended = read(post(path + "/end", adminToken,
                "{\"expectedVersion\":" + activeVersion + "}").andExpect(status().isOk()));
        post(path + "/reject", adminToken, rejectionRequest(ended.path("version").asLong(), "Valid feedback"))
                .andExpect(status().isConflict());
        assertEquals(0, read(get(path + "/rejections", merchantToken).andExpect(status().isOk())).size());

        JsonNode toWithdraw = publishKeepA();
        String withdrawPath = "/api/campaigns/" + toWithdraw.path("campaignId").asLong();
        post(withdrawPath + "/withdraw", merchantToken,
                "{\"expectedVersion\":" + toWithdraw.path("version").asLong() + "}").andExpect(status().isOk());
        assertEquals(0, read(get(withdrawPath + "/rejections", merchantToken).andExpect(status().isOk())).size());
    }

    @Test
    void rejectionHistoryFollowsPublishedVersionsThroughLayoutCorrectionsActivationAndRollback() throws Exception {
        JsonNode other = publishKeepA();
        long otherId = other.path("campaignId").asLong();
        String otherPath = "/api/campaigns/" + otherId;
        JsonNode otherActive = read(post(otherPath + "/activate", adminToken,
                "{\"expectedVersion\":" + other.path("version").asLong() + "}").andExpect(status().isOk()));

        JsonNode draft = createCampaign(List.of());
        long campaignId = draft.path("campaignId").asLong();
        long layoutB = draft.path("layoutBId").asLong();
        String path = "/api/campaigns/" + campaignId;
        JsonNode first = publishCorrectedLayout(draft, layoutB, 1, products.get(0));
        JsonNode rejected = read(post(path + "/reject", adminToken,
                rejectionRequest(first.path("version").asLong(), "First review")).andExpect(status().isOk()));
        JsonNode firstHistory = read(get(path + "/rejections", merchantToken).andExpect(status().isOk())).get(0);
        assertEquals(com.fasterxml.jackson.databind.node.NullNode.getInstance(), draft.get("unresolvedRejection"));
        assertEquals(com.fasterxml.jackson.databind.node.NullNode.getInstance(), first.get("unresolvedRejection"));
        assertEquals(firstHistory, rejected.get("unresolvedRejection"));
        get(path, merchantToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.unresolvedRejection.feedback").value("First review"));
        JsonNode page = read(get("/api/campaigns", merchantToken).andExpect(status().isOk()));
        assertTrue(java.util.stream.StreamSupport.stream(page.path("items").spliterator(), false)
                .anyMatch(item -> item.path("campaignId").asLong() == campaignId
                        && item.path("unresolvedRejection").equals(firstHistory)));
        post(path + "/publish", merchantToken, "{\"expectedVersion\":" + rejected.path("version").asLong() + "}")
                .andExpect(status().isConflict());
        assertEquals(firstHistory, read(get(path, merchantToken).andExpect(status().isOk())).get("unresolvedRejection"));


        JsonNode second = publishCorrectedLayout(rejected, layoutB, 2, products.get(1));
        JsonNode rejectedAgain = read(post(path + "/reject", adminToken,
                rejectionRequest(second.path("version").asLong(), "Second review")).andExpect(status().isOk()));
        JsonNode history = read(get(path + "/rejections", merchantToken).andExpect(status().isOk()));
        assertEquals(2, history.size());
        assertEquals(com.fasterxml.jackson.databind.node.NullNode.getInstance(), second.get("unresolvedRejection"));
        assertEquals(history.get(0), rejectedAgain.get("unresolvedRejection"));
        assertEquals(firstHistory, history.get(1));
        assertEquals("Second review", history.get(0).path("feedback").asText());
        assertEquals(first.path("version").asLong(), history.get(1).path("campaignVersion").asLong());
        assertEquals(second.path("version").asLong(), history.get(0).path("campaignVersion").asLong());
        assertEquals(layoutB, history.get(1).path("layoutId").asLong());
        assertEquals(layoutB, history.get(0).path("layoutId").asLong());
        assertEquals(2, history.get(1).path("layoutVersion").asLong());
        assertEquals(3, history.get(0).path("layoutVersion").asLong());
        assertTrue(history.get(0).path("historyId").asLong() > history.get(1).path("historyId").asLong());
        assertEquals(otherActive, read(get(otherPath, adminToken).andExpect(status().isOk())));
        get("/api/storefront/active-layout", adminToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.campaign.campaignId").value(otherId));

        JsonNode third = publishCorrectedLayout(rejectedAgain, layoutB, 3, products.get(2));
        JsonNode active = read(post(path + "/activate", adminToken,
                "{\"expectedVersion\":" + third.path("version").asLong() + "}").andExpect(status().isOk()));
        assertEquals("ACTIVE", active.path("status").asText());
        get("/api/storefront/active-layout", adminToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.layout.layoutId").value(layoutB))
                .andExpect(jsonPath("$.layout.version").value(4));
        assertEquals(history, read(get(path + "/rejections", merchantToken).andExpect(status().isOk())));
        post(path + "/rollback", adminToken, "{\"expectedVersion\":" + active.path("version").asLong() + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.campaign.campaignId").value(otherId));
        assertEquals(history, read(get(path + "/rejections", merchantToken).andExpect(status().isOk())));

        assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM storefront_layout_revision WHERE layout_id=?",
                Integer.class, layoutB));
    }

    @Test
    void historyWriteFailureRollsBackRejection() throws Exception {
        JsonNode published = publishKeepA();
        long campaignId = published.path("campaignId").asLong();
        String path = "/api/campaigns/" + campaignId;
        String feedback = "Audit write failure";
        doThrow(new DataIntegrityViolationException("Simulated history write failure")).when(campaignRepository)
                .recordRejection(eq(storeId), any(), any(), eq(adminUserId), eq(feedback));
        String body = rejectionRequest(published.path("version").asLong(), feedback);

        var failure = post(path + "/reject", adminToken, body).andExpect(status().isConflict()).andReturn();
        assertInstanceOf(DataIntegrityViolationException.class, failure.getResolvedException());
        assertEquals(published, read(get(path, adminToken).andExpect(status().isOk())));
        assertEquals(0, read(get(path + "/rejections", merchantToken).andExpect(status().isOk())).size());
    }

    @Test
    void competingRejectionAndActivationAllowExactlyOneTransition() throws Exception {
        JsonNode published = publishKeepA();
        String path = "/api/campaigns/" + published.path("campaignId").asLong();
        long version = published.path("version").asLong();
        String rejection = rejectionRequest(version, "Concurrent review");
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var reject = executor.submit(() -> {
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return post(path + "/reject", adminToken, rejection).andReturn().getResponse().getStatus();
            });
            var activate = executor.submit(() -> {
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return post(path + "/activate", adminToken, "{\"expectedVersion\":" + version + "}")
                        .andReturn().getResponse().getStatus();
            });
            start.countDown();

            int rejectionStatus = reject.get(15, TimeUnit.SECONDS);
            int activationStatus = activate.get(15, TimeUnit.SECONDS);
            assertEquals(java.util.Set.of(200, 409), java.util.Set.of(rejectionStatus, activationStatus));
            JsonNode campaign = read(get(path, adminToken).andExpect(status().isOk()));
            assertEquals(version + 1, campaign.path("version").asLong());
            assertEquals(rejectionStatus == 200 ? "DRAFT" : "ACTIVE", campaign.path("status").asText());
            JsonNode history = read(get(path + "/rejections", merchantToken).andExpect(status().isOk()));
            assertEquals(rejectionStatus == 200 ? 1 : 0, history.size());
        } finally {
            executor.shutdownNow();
        }
    }

    private JsonNode publishCorrectedLayout(JsonNode draft, long layoutB, long layoutVersion, int productId) throws Exception {
        String layoutPath = "/api/layouts/" + layoutB;
        put(layoutPath + "/placements", merchantToken, placementRequest(layoutVersion, new int[] {productId},
                new String[] {"BANNER"}, new int[] {1}, new int[] {1}, new Long[] {null})).andExpect(status().isOk());
        post(layoutPath + "/ready", merchantToken, "{\"expectedVersion\":" + (layoutVersion + 1) + "}")
                .andExpect(status().isOk());
        String path = "/api/campaigns/" + draft.path("campaignId").asLong();
        JsonNode decision = read(put(path + "/decision", merchantToken,
                "{\"expectedVersion\":" + draft.path("version").asLong() + ",\"decision\":\"CHOOSE_B\"}")
                .andExpect(status().isOk()));
        post(path + "/publish", merchantToken, "{\"expectedVersion\":" + draft.path("version").asLong() + "}")
                .andExpect(status().isConflict());
        return read(post(path + "/publish", merchantToken,
                "{\"expectedVersion\":" + decision.path("version").asLong() + "}").andExpect(status().isOk()));
    }

    @Test
    void placementBlocksAreValidatedVersionedAndRecheckedBeforePublish() throws Exception {
        long bundle = recommendation(RecType.BUNDLE, List.of(products.get(0), products.get(1)),
                ReviewStatus.APPROVED, true);
        long overlapping = recommendation(RecType.BANNER, List.of(products.get(0)),
                ReviewStatus.APPROVED, true);
        JsonNode created = createCampaign(List.of());
        long campaignId = created.path("campaignId").asLong();
        long layoutA = created.path("layoutAId").asLong();
        long layoutB = created.path("layoutBId").asLong();

        BigDecimal expectedA = snapshotProductScore(products);
        get("/api/layouts/" + layoutA + "/preview", merchantToken).andExpect(status().isOk())
                .andExpect(result -> assertDecimal(expectedA,
                        json.readTree(result.getResponse().getContentAsString()).path("weightedUtilityScore").decimalValue()));

        put("/api/layouts/" + layoutB + "/placements", merchantToken,
                placements(1, bundle)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(result -> assertDecimal(snapshotProductScore(products.subList(0, 2)),
                        json.readTree(result.getResponse().getContentAsString()).path("weightedUtilityScore").decimalValue()));
        put("/api/layouts/" + layoutB + "/placements", merchantToken, placements(1, bundle))
                .andExpect(status().isConflict());
        put("/api/layouts/" + layoutB + "/placements", merchantToken,
                placements(2, bundle, overlapping)).andExpect(status().isOk())
                .andExpect(jsonPath("$.placementCount").value(3))
                .andExpect(jsonPath("$.distinctProductCount").value(2));

        long pending = recommendation(RecType.FBT, List.of(products.get(1), products.get(2)),
                ReviewStatus.PENDING_REVIEW, false);
        put("/api/layouts/" + layoutB + "/placements", merchantToken, placements(3, pending))
                .andExpect(status().isConflict());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/layouts/{id}/ready", layoutB)
                        .header("Authorization", bearer(merchantToken)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"));

        JsonNode decision = read(put("/api/campaigns/" + campaignId + "/decision", merchantToken,
                "{\"expectedVersion\":1,\"decision\":\"CHOOSE_B\"}").andExpect(status().isOk()));
        setRecommendation(bundle, ReviewStatus.APPROVED, false);
        get("/api/layouts/" + layoutB, merchantToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.placements[0].valid").value(true));
        jdbc.update("UPDATE product SET status='INACTIVE' WHERE product_id=?", products.get(0));
        get("/api/layouts/" + layoutB, merchantToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.placements[0].valid").value(false))
                .andExpect(jsonPath("$.placements[1].valid").value(false))
                .andExpect(jsonPath("$.placements[2].valid").value(true));
        post("/api/campaigns/" + campaignId + "/publish", merchantToken,
                "{\"expectedVersion\":" + decision.path("version").asLong() + "}")
                .andExpect(status().isConflict());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/layouts/{id}/ready", layoutB)
                        .header("Authorization", bearer(merchantToken)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":3}"))
                .andExpect(status().isConflict());
    }

    @Test
    void productReusePreservesIndependentPlacementsAndDistinctUtility() throws Exception {
        int a = products.get(0), b = products.get(1), c = products.get(2);
        long layout = createCampaign(List.of()).path("layoutBId").asLong();
        String path = "/api/layouts/" + layout + "/placements";
        var draft = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(placementRequest(1,
                new int[] {a, b, a, c, a}, new String[] {"BUNDLE", "BUNDLE", "BUNDLE", "BUNDLE", "BANNER"},
                new int[] {1, 1, 2, 2, 1}, new int[] {1, 2, 3, 4, 1},
                new Long[] {null, null, null, null, null}));
        JsonNode saved = read(put(path, merchantToken, draft.toString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.placementCount").value(5))
                .andExpect(jsonPath("$.distinctProductCount").value(3)));
        assertDecimal(snapshotProductScore(List.of(a, b, c)), saved.path("weightedUtilityScore").decimalValue());
        var ids = new java.util.HashSet<Long>();
        for (var row : saved.path("placements")) assertTrue(ids.add(row.path("placementId").asLong()));
        assertTrue(ids.stream().allMatch(id -> id > 0));
        var next = json.createObjectNode();
        next.put("expectedVersion", saved.path("version").asLong());
        var rows = next.putArray("placements");
        long movedId = 0;
        for (var row : saved.path("placements")) {
            if (row.path("zone").asText().equals("BANNER")) continue;
            var item = rows.addObject();
            for (var field : List.of("placementId", "productId", "zone", "blockNo", "position", "sourceRecommendationId")) {
                item.set(field, row.path(field));
            }
            if (item.path("blockNo").asInt() == 1 && item.path("productId").asInt() == a) {
                item.put("position", 5);
                movedId = item.path("placementId").asLong();
            }
        }
        JsonNode updated = read(put(path, merchantToken, next.toString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.placementCount").value(4)));
        long verifiedId = movedId;
        assertTrue(java.util.stream.StreamSupport.stream(updated.path("placements").spliterator(), false)
                .anyMatch(row -> row.path("placementId").asLong() == verifiedId && row.path("position").asInt() == 5));
        assertEquals(updated.path("placements"), read(get("/api/layouts/" + layout, merchantToken)
                .andExpect(status().isOk())).path("placements"));
        put(path, merchantToken, next.toString()).andExpect(status().isConflict());
        next.put("expectedVersion", updated.path("version").asLong());
        var extra = rows.addObject();
        extra.put("productId", a).put("zone", "BUNDLE").put("blockNo", 1).put("position", 8);
        put(path, merchantToken, next.toString()).andExpect(status().isBadRequest());
        rows.remove(rows.size() - 1);
        var duplicateId = ((com.fasterxml.jackson.databind.node.ObjectNode) rows.get(0)).deepCopy();
        duplicateId.put("zone", "BANNER").put("blockNo", 1).put("position", 1);
        rows.add(duplicateId);
        put(path, merchantToken, next.toString()).andExpect(status().isBadRequest());
        duplicateId.put("placementId", Long.MAX_VALUE);
        put(path, merchantToken, next.toString()).andExpect(status().isNotFound());
        assertEquals(updated.path("placements"), read(get("/api/layouts/" + layout, merchantToken)
                .andExpect(status().isOk())).path("placements"));
    }

    @Test
    void placementsCanSplitRecommendationsAndSimulationPinsTheSavedProductRevision() throws Exception {
        long bundle = recommendation(RecType.BUNDLE, List.of(products.get(0), products.get(1)),
                ReviewStatus.APPROVED, true);
        JsonNode created = createCampaign(List.of(bundle));
        long layoutB = created.path("layoutBId").asLong();

        put("/api/layouts/" + layoutB + "/placements", merchantToken,
                placementRequest(1, new int[] {products.get(0), products.get(1)},
                        new String[] {"BUNDLE", "CROSS_SELL"}, new int[] {1, 1},
                        new int[] {1, 1}, new Long[] {bundle, bundle}))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.placements.length()").value(2))
                .andExpect(jsonPath("$.placements[0].sourceRecommendationId").value(bundle))
                .andExpect(jsonPath("$.placements[1].sourceRecommendationId").value(bundle));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM recommendation_item WHERE recommendation_id=?",
                Integer.class, bundle), "editing B must not alter F06 recommendation evidence");
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM storefront_layout_revision WHERE layout_id=? AND version=2",
                Integer.class, layoutB));
        assertEquals(2, jdbc.queryForObject("""
                SELECT COUNT(*) FROM layout_placement
                WHERE layout_id=? AND recommendation_id=? AND product_id IN (?,?)
                """, Integer.class, layoutB, bundle, products.get(0), products.get(1)));

        put("/api/layouts/" + layoutB + "/placements", merchantToken,
                placementRequest(2, new int[] {products.get(0)}, new String[] {"BUNDLE"},
                        new int[] {1}, new int[] {1}, new Long[] {bundle}))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.placements.length()").value(1));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM recommendation_item WHERE recommendation_id=?",
                Integer.class, bundle), "removing a placement must retain F06 evidence");
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM layout_placement WHERE layout_id=?",
                Integer.class, layoutB));
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM storefront_layout_revision WHERE layout_id=? AND version=3",
                Integer.class, layoutB));

        post("/api/layouts/" + layoutB + "/ready", merchantToken, "{\"expectedVersion\":3}")
                .andExpect(status().isConflict());
        String incompleteRevision = jdbc.queryForObject(
                "SELECT placements_json FROM storefront_layout_revision WHERE layout_id=? AND version=3",
                String.class, layoutB);
        put("/api/layouts/" + layoutB + "/placements", merchantToken,
                placementRequest(3, new int[] {products.get(0), products.get(1), products.get(2)},
                        new String[] {"BUNDLE", "BUNDLE", "BUNDLE"}, new int[] {1, 1, 1},
                        new int[] {1, 2, 3}, new Long[] {bundle, bundle, null}))
                .andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(true));
        post("/api/layouts/" + layoutB + "/ready", merchantToken, "{\"expectedVersion\":4}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY"));
        JsonNode report = read(post("/api/campaigns/" + created.path("campaignId").asLong() + "/simulations",
                merchantToken, simulationRequest(1, 1, 4, today.plusDays(1), today.plusDays(2)))
                .andExpect(status().isCreated()));
        assertEquals(4, report.path("layouts").get(1).path("layoutVersion").asLong());
        assertEquals("OFFLINE_REPLAY_V4", report.path("algorithmVersion").asText());
        assertEquals(4, jdbc.queryForObject("""
                SELECT layout_version FROM comparison_report_layout
                WHERE report_id=? AND role='B'
                """, Integer.class, report.path("reportId").asLong()));
        assertEquals(incompleteRevision, jdbc.queryForObject(
                "SELECT placements_json FROM storefront_layout_revision WHERE layout_id=? AND version=3",
                String.class, layoutB));
    }

    @Test
    void manualPlacementsUseSnapshotUtilityAndCurrentProductEligibility() throws Exception {
        JsonNode created = createCampaign(List.of());
        long layoutB = created.path("layoutBId").asLong();

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/layouts/products")
                .param("snapshotId", String.valueOf(snapshotId))
                .param("q", "Layout product")
                .param("page", "0")
                .param("pageSize", "10")
                .header("Authorization", bearer(merchantToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.items[0].snapshotWeightedUtility").isNotEmpty())
                .andExpect(jsonPath("$.items[0].productStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.items[0].sellableQuantity").value(10))
                .andExpect(jsonPath("$.items[0].eligible").value(true));

        put("/api/layouts/" + layoutB + "/placements", merchantToken,
                "{\"expectedVersion\":1,\"recommendationIds\":[]}")
                .andExpect(status().isBadRequest());
        int recommendationItemsBeforeManualPlacement = jdbc.queryForObject(
                "SELECT COUNT(*) FROM recommendation_item", Integer.class);
        put("/api/layouts/" + layoutB + "/placements", merchantToken,
                placementRequest(1, new int[] {products.get(2)}, new String[] {"BANNER"},
                        new int[] {1}, new int[] {1}, new Long[] {null}))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.placements[0].sourceRecommendationId").isEmpty())
                .andExpect(jsonPath("$.placements[0].recommendationId").isEmpty());
        assertEquals(recommendationItemsBeforeManualPlacement,
                jdbc.queryForObject("SELECT COUNT(*) FROM recommendation_item", Integer.class),
                "a manual placement must not create F06 evidence");
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM storefront_layout_revision WHERE layout_id=? AND version=2",
                Integer.class, layoutB));
    }

    @Test
    void ineligibleManualProductAndRepeatedProductAreRejectedWithoutChangingRevision() throws Exception {
        long layoutB = createCampaign(List.of()).path("layoutBId").asLong();
        String repeated = placementRequest(1, new int[] {products.get(0), products.get(0)},
                new String[] {"BANNER", "BANNER"}, new int[] {1, 1}, new int[] {1, 2},
                new Long[] {null, null});
        put("/api/layouts/" + layoutB + "/placements", merchantToken, repeated)
                .andExpect(status().isBadRequest());

        jdbc.update("UPDATE product SET status='INACTIVE' WHERE product_id=?", products.get(0));
        put("/api/layouts/" + layoutB + "/placements", merchantToken,
                placementRequest(1, new int[] {products.get(0)}, new String[] {"BANNER"},
                        new int[] {1}, new int[] {1}, new Long[] {null}))
                .andExpect(status().isConflict());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM layout_placement WHERE layout_id=?",
                Integer.class, layoutB));
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM storefront_layout_revision WHERE layout_id=? AND version=1",
                Integer.class, layoutB));
    }

    @Test
    void openApiExposesF07F08OperationsAndSchemas() throws Exception {
        String document = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode openApi = json.readTree(document);
        JsonNode paths = openApi.path("paths");
        for (String path : List.of("/api/layouts", "/api/layouts/products", "/api/layouts/{id}/placements", "/api/campaigns",
                "/api/campaigns/{id}/simulations", "/api/campaigns/{id}/activate",
                "/api/campaigns/{id}/rollback", "/api/campaigns/{id}/reject", "/api/campaigns/{id}/rejections",
                "/api/storefront/active-layout", "/api/layouts/analyses", "/api/layouts/recommendations")) {
            assertTrue(paths.has(path), "Missing OpenAPI path " + path);
        }
        assertTrue(paths.path("/api/campaigns").path("post").path("responses").has("201"));
        assertTrue(openApi.path("components").path("schemas").has("CampaignReportView"));
        JsonNode schemas = openApi.path("components").path("schemas");
        for (String schema : List.of("LayoutView", "ReportLayoutView")) {
            JsonNode fields = schemas.path(schema).path("properties");
            assertTrue(fields.path("priorityCoverage").path("type").toString().contains("null"));
            assertTrue(fields.has("priorityCoverageDenominator"));
        }
        JsonNode saveRequest = openApi.path("components").path("schemas").path("SavePlacementsRequest");
        assertTrue(saveRequest.path("properties").has("placements"));
        assertFalse(saveRequest.path("properties").has("recommendationIds"));
        assertTrue(openApi.path("components").path("schemas").has("PlacementRequest"));
        assertTrue(openApi.path("tags").toString().contains("F07 Layouts and F08 Campaigns"));
        JsonNode create = schemas.path("CreateCampaignRequest").path("properties");
        assertTrue(create.has("miningRunId") && create.has("snapshotId") && create.has("recommendationIds"));
        assertTrue(schemas.path("CampaignView").path("properties").has("analysis"));
        assertTrue(schemas.path("CampaignView").path("properties").path("miningRunId").path("type").toString().contains("null"));
        assertTrue(schemas.path("CampaignReportView").path("properties").has("miningRunId"));
        assertTrue(schemas.has("AnalysisOption") && schemas.has("AnalysisSummary"));
        JsonNode rejectRequest = schemas.path("RejectCampaignRequest");
        assertTrue(rejectRequest.path("required").toString().contains("\"expectedVersion\""));
        assertTrue(rejectRequest.path("required").toString().contains("\"feedback\""));
        assertFalse(rejectRequest.path("additionalProperties").asBoolean(true));
        assertTrue(schemas.has("CampaignRejectionView"));

    }

    @Test
    void offlineSimulationExcludesTrainingIdsKeepsIdenticalCartsAndPinsLayoutVersions() throws Exception {
        long bundle = recommendation(RecType.BUNDLE, List.of(products.get(0), products.get(1)),
                ReviewStatus.APPROVED, true);
        JsonNode created = createCampaign(List.of(bundle));
        long campaignId = created.path("campaignId").asLong();
        long layoutA = created.path("layoutAId").asLong();
        long layoutB = created.path("layoutBId").asLong();
        transaction(today.minusDays(1), products, new String[] {"10.00", "10.00", "5.00"},
                new String[] {"2.00", "4.00", "1.00"});
        transaction(today, List.of(products.get(1), products.get(2)),
                new String[] {"10.00", "5.00"}, new String[] {"4.00", "1.00"});

        put("/api/layouts/" + layoutB + "/placements", merchantToken,
                placementRequest(1, new int[] {products.get(0), products.get(1)},
                        new String[] {"BUNDLE", "BUNDLE"}, new int[] {1, 1},
                        new int[] {1, 2}, new Long[] {bundle, bundle}))
                .andExpect(status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/layouts/{id}/ready", layoutB)
                        .header("Authorization", bearer(merchantToken)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":2}"))
                .andExpect(status().isOk());

        long trainingId = transactionIdFor(trainingDay);
        List<Integer> evaluationIds = jdbc.query("""
                SELECT t.transaction_id FROM sales_transaction t
                WHERE t.store_id=? AND NOT EXISTS (
                    SELECT 1 FROM utility_matrix_item m WHERE m.snapshot_id=? AND m.transaction_id=t.transaction_id)
                ORDER BY t.transaction_id
                """, (rs, row) -> rs.getInt(1), storeId, snapshotId);
        assertEquals(2, evaluationIds.size());

        post("/api/campaigns/" + campaignId + "/simulations", merchantToken,
                simulationRequest(1, 1, 2, trainingDay, trainingDay.plusDays(1)))
                .andExpect(status().isBadRequest());

        JsonNode report = read(post("/api/campaigns/" + campaignId + "/simulations", merchantToken,
                simulationRequest(1, 1, 2, today.minusDays(1), today))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.simulated").value(true))
                .andExpect(jsonPath("$.createdBy").value(merchantUserId))
                .andExpect(result -> assertEquals(2,
                        json.readTree(result.getResponse().getContentAsString()).path("evaluationCount").asInt())));
        assertEquals(64, report.path("datasetHash").asText().length());
        JsonNode reportA = report.path("layouts").get(0);
        JsonNode reportB = report.path("layouts").get(1);
        assertEquals(1, reportA.path("layoutVersion").asLong());
        assertEquals(2, reportB.path("layoutVersion").asLong());
        assertEquals(2, reportB.path("hitRate").path("numerator").asInt());
        assertEquals(2, reportB.path("hitRate").path("denominator").asInt());
        assertDecimal(new BigDecimal("0.500000"), reportB.path("bundleConversion").path("rate").decimalValue());
        assertTrue(report.path("assumptions").path("bundleConversion").asText().contains("saved B layout revision"));
        assertDecimal(new BigDecimal("0.714286"), reportB.path("capturedUtility").path("rate").decimalValue());
        assertDecimal(BigDecimal.ZERO, reportB.path("priorityCoverage").decimalValue());
        assertEquals(2, reportB.path("priorityCoverageDenominator").asInt());
        assertEquals(evaluationIds, jdbc.query("""
                SELECT transaction_id FROM comparison_report_transaction
                WHERE report_id=? ORDER BY transaction_id
                """, (rs, row) -> rs.getInt(1), report.path("reportId").asLong()));
        assertFalse(evaluationIds.contains(trainingId));
        for (String reader : List.of(adminToken, merchantToken)) {
            get("/api/campaigns", reader).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].campaignId").value(campaignId));
            get("/api/campaigns/" + campaignId + "/reports", reader).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].reportId").value(report.path("reportId").asLong()));
            get("/api/campaign-reports/" + report.path("reportId").asLong(), reader).andExpect(status().isOk())
                    .andExpect(jsonPath("$.simulated").value(true))
                    .andExpect(jsonPath("$.layouts[1].priorityCoverageDenominator").value(2));
        }
        post("/api/campaigns/" + campaignId + "/simulations", adminToken,
                simulationRequest(1, 1, 2, today.minusDays(1), today)).andExpect(status().isForbidden());
        get("/api/campaign-reports/" + report.path("reportId").asLong(), foreignToken)
                .andExpect(status().isNotFound());
        get("/api/campaigns/" + campaignId + "/reports", foreignToken)
                .andExpect(status().isNotFound());

        put("/api/layouts/" + layoutB + "/placements", merchantToken, placements(2, bundle))
                .andExpect(status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/layouts/{id}/ready", layoutB)
                        .header("Authorization", bearer(merchantToken)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":3}"))
                .andExpect(status().isOk());
        get("/api/campaign-reports/" + report.path("reportId").asLong(), merchantToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.layouts[1].layoutVersion").value(2));
        put("/api/campaigns/" + campaignId + "/decision", merchantToken,
                "{\"expectedVersion\":1,\"decision\":\"CHOOSE_B\",\"reportId\":"
                        + report.path("reportId").asLong() + "}")
                .andExpect(status().isConflict());
    }

    @Test
    void zeroDenominatorsAreNullAndPublishDoesNotChangeActiveStorefrontUntilActivation() throws Exception {
        JsonNode created = createCampaign(List.of());
        long campaignId = created.path("campaignId").asLong();
        long layoutA = created.path("layoutAId").asLong();
        long layoutB = created.path("layoutBId").asLong();
        long bundle = recommendation(RecType.BUNDLE, List.of(products.get(0), products.get(1)),
                ReviewStatus.APPROVED, true);
        put("/api/layouts/" + layoutB + "/placements", merchantToken, placements(1, bundle))
                .andExpect(status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/layouts/{id}/ready", layoutB)
                        .header("Authorization", bearer(merchantToken)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":2}"))
                .andExpect(status().isOk());

        JsonNode report = read(post("/api/campaigns/" + campaignId + "/simulations", merchantToken,
                simulationRequest(1, 1, 2, today.plusDays(2), today.plusDays(3)))
                .andExpect(status().isCreated()));
        assertEquals(0, report.path("evaluationCount").asInt());
        for (JsonNode layout : report.path("layouts")) {
            assertTrue(layout.path("hitRate").path("rate").isNull());
            assertTrue(layout.path("bundleConversion").path("rate").isNull());
            assertTrue(layout.path("capturedUtility").path("rate").isNull());
        }

        JsonNode decided = read(put("/api/campaigns/" + campaignId + "/decision", merchantToken,
                "{\"expectedVersion\":1,\"decision\":\"KEEP_A\"}").andExpect(status().isOk()));
        JsonNode published = read(post("/api/campaigns/" + campaignId + "/publish", merchantToken,
                "{\"expectedVersion\":" + decided.path("version").asLong() + "}")
                .andExpect(status().isOk()));
        get("/api/storefront/active-layout", adminToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultLayout").value(true))
                .andExpect(jsonPath("$.layout").isEmpty());
        JsonNode activated = read(post("/api/campaigns/" + campaignId + "/activate", adminToken,
                "{\"expectedVersion\":" + published.path("version").asLong() + "}")
                .andExpect(status().isOk()));
        get("/api/storefront/active-layout", adminToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultLayout").value(false))
                .andExpect(jsonPath("$.layout.layoutId").value(layoutA));
        post("/api/campaigns/" + campaignId + "/end", adminToken,
                "{\"expectedVersion\":" + activated.path("version").asLong() + "}")
                .andExpect(status().isOk());
        get("/api/storefront/active-layout", adminToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultLayout").value(true));
    }

    @Test
    void rollbackWithoutPriorActiveCampaignReturnsStorefrontToDefault() throws Exception {
        JsonNode published = publishKeepA();
        long campaignId = published.path("campaignId").asLong();
        JsonNode active = read(post("/api/campaigns/" + campaignId + "/activate", adminToken,
                "{\"expectedVersion\":" + published.path("version").asLong() + "}")
                .andExpect(status().isOk()));
        JsonNode rollback = read(post("/api/campaigns/" + campaignId + "/rollback", adminToken,
                "{\"expectedVersion\":" + active.path("version").asLong() + "}")
                .andExpect(status().isOk()));
        assertTrue(rollback.path("defaultLayout").asBoolean());
        assertTrue(rollback.path("campaign").isNull());
        assertEquals("ENDED", jdbc.queryForObject("SELECT status FROM campaign WHERE campaign_id=?",
                String.class, campaignId));
    }

    @Test
    void activationSerializesPerStoreAndRollbackRestoresTheRecordedPreviousCampaign() throws Exception {
        JsonNode first = publishKeepA();
        JsonNode second = publishKeepA();
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var one = executor.submit(() -> activateAfter(start, first.path("campaignId").asLong(), first.path("version").asLong()));
            var two = executor.submit(() -> activateAfter(start, second.path("campaignId").asLong(), second.path("version").asLong()));
            start.countDown();
            one.get(20, TimeUnit.SECONDS);
            two.get(20, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM campaign WHERE store_id=? AND status='ACTIVE'",
                Integer.class, storeId));

        JsonNode active = read(get("/api/storefront/active-layout", adminToken).andExpect(status().isOk()));
        long currentCampaign = active.path("campaign").path("campaignId").asLong();
        long currentVersion = active.path("campaign").path("version").asLong();
        long previousCampaign = currentCampaign == first.path("campaignId").asLong()
                ? second.path("campaignId").asLong() : first.path("campaignId").asLong();
        JsonNode rollback = read(post("/api/campaigns/" + currentCampaign + "/rollback", adminToken,
                "{\"expectedVersion\":" + currentVersion + "}").andExpect(status().isOk()));
        assertEquals(previousCampaign, rollback.path("campaign").path("campaignId").asLong());
        assertEquals(rollback.path("campaign").path("selectedLayoutId").asLong(),
                rollback.path("layout").path("layoutId").asLong());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM campaign WHERE store_id=? AND status='ACTIVE'",
                Integer.class, storeId));
        assertEquals("ENDED", jdbc.queryForObject("SELECT status FROM campaign WHERE campaign_id=?",
                String.class, currentCampaign));
    }

    @Test
    void rollbackRefusesLegacyDuplicateGroupsWithoutChangingRevisionsOrReplay() throws Exception {
        int a = products.get(0), b = products.get(1), c = products.get(2);
        JsonNode created = createCampaign(List.of());
        long priorId = created.path("campaignId").asLong();
        long layoutId = created.path("layoutBId").asLong();
        String layout = "/api/layouts/" + layoutId;
        String[] zones = {"BUNDLE", "BUNDLE", "BUNDLE", "BUNDLE"};
        int[] blocks = {1, 1, 2, 2}, positions = {1, 2, 3, 4};
        put(layout + "/placements", merchantToken, placementRequest(1,
                new int[] {a, b, a, c}, zones, blocks, positions, new Long[4]))
                .andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(true));
        post(layout + "/ready", merchantToken, "{\"expectedVersion\":2}").andExpect(status().isOk());
        JsonNode report = read(post("/api/campaigns/" + priorId + "/simulations", merchantToken,
                simulationRequest(campaign(priorId).path("version").asLong(), 1, 2, today, today))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assumptions.layoutBPlacementCount").value(4))
                .andExpect(jsonPath("$.assumptions.layoutBDistinctProductCount").value(3)));

        String revisionSql = """
                SELECT placements_json FROM storefront_layout_revision
                WHERE layout_id=? ORDER BY version
                """;
        var originalRevisions = jdbc.queryForList(revisionSql, String.class, layoutId);
        put(layout + "/placements", merchantToken, placementRequest(2,
                new int[] {a, b, a, b}, zones, blocks, positions, new Long[4]))
                .andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(false));
        var beforeRollback = jdbc.queryForList(revisionSql, String.class, layoutId);
        assertEquals(originalRevisions, beforeRollback.subList(0, originalRevisions.size()));

        // Model an ACTIVE revision accepted before duplicate group validation existed.
        jdbc.update("UPDATE storefront_layout SET status='READY' WHERE layout_id=?", layoutId);
        jdbc.update("UPDATE campaign SET status='ACTIVE',decision='CHOOSE_B',selected_layout_id=? WHERE campaign_id=?",
                layoutId, priorId);
        JsonNode published = publishKeepA();
        long currentId = published.path("campaignId").asLong();
        String current = "/api/campaigns/" + currentId;
        JsonNode active = read(post(current + "/activate", adminToken,
                "{\"expectedVersion\":" + published.path("version").asLong() + "}").andExpect(status().isOk()));
        post(current + "/rollback", adminToken, "{\"expectedVersion\":" + active.path("version").asLong() + "}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value(
                        "Layout B validation failed: Bundle Block 2: A bundle with the same products already exists in Bundle Block 1."));
        assertEquals("ENDED", campaign(priorId).path("status").asText());
        assertEquals(active, campaign(currentId));
        assertEquals(beforeRollback, jdbc.queryForList(revisionSql, String.class, layoutId));
        assertEquals(report, read(get("/api/campaign-reports/" + report.path("reportId").asLong(), adminToken)
                .andExpect(status().isOk())));
    }

    // ---- DEC-20261119-06: owner zone caps, top-K baseline and equal-size simulation; F08 saved-block semantics started in OFFLINE_REPLAY_V3.

    @Test
    void policyExposesTheOwnerZoneCapacities() throws Exception {
        JsonNode policy = read(get("/api/layouts/policy", merchantToken).andExpect(status().isOk()));
        var caps = new java.util.HashMap<String, List<Integer>>();
        for (JsonNode zone : policy.path("zones")) caps.put(zone.path("zone").asText(), List.of(zone.path("maxBlocks").asInt(), zone.path("maxProducts").asInt()));
        assertEquals(java.util.Map.of("BASELINE", List.of(77, 77), "BANNER", List.of(5, 5), "BUNDLE", List.of(6, 24),
                "CROSS_SELL", List.of(3, 12), "FBT", List.of(3, 12), "PROMOTION", List.of(6, 24)), caps);
    }

    @Test
    void promotionActivationFreezesPricesRequiresStoreAdminBelowCostConfirmationAndPublishesSafely() throws Exception {
        int productId = products.get(0);
        jdbc.update("UPDATE product SET cost_price=9 WHERE store_id=? AND product_id=?", storeId, productId);
        JsonNode created = createCampaign(List.of());
        long campaignId = created.path("campaignId").asLong();
        long layoutB = created.path("layoutBId").asLong();
        put("/api/layouts/" + layoutB + "/placements", merchantToken,
                "{\"expectedVersion\":1,\"placements\":[{\"productId\":" + productId
                        + ",\"zone\":\"PROMOTION\",\"blockNo\":1,\"position\":1,\"sourceRecommendationId\":null}]}")
                .andExpect(status().isOk());
        JsonNode promotion = createProductPromotion(campaignId, layoutB, productId, "20.00");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/layouts/" + layoutB + "/ready").header("Authorization", bearer(merchantToken))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":2}"))
                .andExpect(status().isOk());
        JsonNode decision = read(put("/api/campaigns/" + campaignId + "/decision", merchantToken,
                "{\"expectedVersion\":1,\"decision\":\"CHOOSE_B\"}").andExpect(status().isOk()));
        read(post("/api/campaigns/" + campaignId + "/promotions/validation", merchantToken, "{}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(true)));
        JsonNode published = read(post("/api/campaigns/" + campaignId + "/publish", merchantToken,
                "{\"expectedVersion\":" + decision.path("version").asLong() + "}")
                .andExpect(status().isOk()));

        post("/api/campaigns/" + campaignId + "/activate", adminToken,
                "{\"expectedVersion\":" + published.path("version").asLong() + "}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROMOTION_BELOW_COST"));
        assertNull(jdbc.queryForObject("SELECT reference_price FROM campaign_promotion WHERE promotion_id=?",
                BigDecimal.class, promotion.path("promotionId").asLong()));

        JsonNode active = read(post("/api/campaigns/" + campaignId + "/activate", adminToken,
                "{\"expectedVersion\":" + published.path("version").asLong()
                        + ",\"confirmBelowCost\":true}").andExpect(status().isOk()));
        assertEquals("ACTIVE", active.path("status").asText());
        assertEquals(new BigDecimal("10.00"), jdbc.queryForObject(
                "SELECT reference_price FROM campaign_promotion WHERE promotion_id=?", BigDecimal.class,
                promotion.path("promotionId").asLong()));
        assertEquals(new BigDecimal("9.00"), jdbc.queryForObject(
                "SELECT reference_cost FROM campaign_promotion WHERE promotion_id=?", BigDecimal.class,
                promotion.path("promotionId").asLong()));
        assertEquals(new BigDecimal("8.00"), jdbc.queryForObject(
                "SELECT final_price FROM campaign_promotion WHERE promotion_id=?", BigDecimal.class,
                promotion.path("promotionId").asLong()));
        assertEquals(adminUserId, jdbc.queryForObject(
                "SELECT approved_by FROM campaign_promotion WHERE promotion_id=?", Integer.class,
                promotion.path("promotionId").asLong()));

        String slug = jdbc.queryForObject("SELECT slug FROM store WHERE store_id=?", String.class, storeId);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/storefront/" + slug + "/products/" + productId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sellingPrice").value(10))
                .andExpect(jsonPath("$.promotion.referencePrice").value(10))
                .andExpect(jsonPath("$.promotion.discountAmount").value(2))
                .andExpect(jsonPath("$.promotion.promotionalPrice").value(8))
                .andExpect(jsonPath("$.promotion.startsAt").isString())
                .andExpect(jsonPath("$.costPrice").doesNotExist());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/products/" + productId).header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Layout product 1\",\"categoryId\":null,\"unit\":\"each\","
                                + "\"requiresExpiry\":false,\"sellingPrice\":11,\"costPrice\":9,"
                                + "\"status\":\"ACTIVE\",\"confirmSimilarName\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACTIVE_PROMOTION_PRICE_LOCKED"));

        JsonNode ended = read(post("/api/campaigns/" + campaignId + "/end", adminToken,
                "{\"expectedVersion\":" + active.path("version").asLong() + "}").andExpect(status().isOk()));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/storefront/" + slug + "/products/" + productId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sellingPrice").value(10))
                .andExpect(jsonPath("$.promotion").doesNotExist());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/products/" + productId).header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Layout product 1\",\"categoryId\":null,\"unit\":\"each\","
                                + "\"requiresExpiry\":false,\"sellingPrice\":11,\"costPrice\":9,"
                                + "\"status\":\"ACTIVE\",\"confirmSimilarName\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sellingPrice").value(11));
        assertEquals("ENDED", ended.path("status").asText());
    }

    @Test
    void overlappingProductPromotionsBlockPublishWithActionableConflict() throws Exception {
        int productId = products.get(0);
        JsonNode created = createCampaign(List.of());
        long campaignId = created.path("campaignId").asLong();
        long layoutB = created.path("layoutBId").asLong();
        put("/api/layouts/" + layoutB + "/placements", merchantToken,
                "{\"expectedVersion\":1,\"placements\":[{\"productId\":" + productId
                        + ",\"zone\":\"PROMOTION\",\"blockNo\":1,\"position\":1,\"sourceRecommendationId\":null}]}")
                .andExpect(status().isOk());
        createProductPromotion(campaignId, layoutB, productId, "10.00");
        createProductPromotion(campaignId, layoutB, productId, "15.00");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/layouts/" + layoutB + "/ready").header("Authorization", bearer(merchantToken))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":2}"))
                .andExpect(status().isOk());
        JsonNode decision = read(put("/api/campaigns/" + campaignId + "/decision", merchantToken,
                "{\"expectedVersion\":1,\"decision\":\"CHOOSE_B\"}").andExpect(status().isOk()));
        post("/api/campaigns/" + campaignId + "/publish", merchantToken,
                "{\"expectedVersion\":" + decision.path("version").asLong() + "}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROMOTION_VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("overlap")));
    }

    /** Adds 37 products to one training transaction: ranking becomes p1 (2 transactions), then p0, p2, new1..new37 by id. */
    private List<Integer> fortyProductSnapshot() throws Exception {
        var added = new ArrayList<Integer>();
        for (int i = 1; i <= 37; i++) {
            jdbc.update("""
                    INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status)
                    VALUES (?,?,?,'each',FALSE,10,1,'ACTIVE')
                    """, storeId, "WIDE-" + i, "Wide product " + i);
            added.add(jdbc.queryForObject("SELECT MAX(product_id) FROM product", Integer.class));
            jdbc.update("""
                    INSERT INTO inventory_batch(product_id,batch_code,received_at,initial_quantity,remaining_quantity,status)
                    VALUES (?, ?, CURRENT_TIMESTAMP, 10, 10, 'ACTIVE')
                    """, added.get(added.size() - 1), "WIDE-AVAILABLE-" + i);
        }
        String[] prices = new String[37], costs = new String[37];
        java.util.Arrays.fill(prices, "10.00");
        java.util.Arrays.fill(costs, "3.00");
        transaction(trainingDay, added, prices, costs);
        snapshotId = createSnapshot();
        runId = miningRun(snapshotId, "COMPLETED");
        var ranked = new ArrayList<Integer>(List.of(products.get(1), products.get(0), products.get(2)));
        ranked.addAll(added);
        return ranked;
    }

    private List<Integer> placementProducts(JsonNode layout) {
        return java.util.stream.StreamSupport.stream(layout.path("placements").spliterator(), false)
                .map(item -> item.path("productId").asInt()).toList();
    }

    @Test
    void campaignWithFortyProductsKeepsAllProductsWithinTheIncreasedBaselineCapacity() throws Exception {
        List<Integer> ranked = fortyProductSnapshot();
        JsonNode created = createCampaign(List.of());
        long layoutA = created.path("layoutAId").asLong();
        JsonNode baseline = read(get("/api/layouts/" + layoutA, merchantToken).andExpect(status().isOk()));
        assertEquals(ranked, placementProducts(baseline));
        assertTrue(baseline.path("valid").asBoolean());
        JsonNode params = json.readTree(jdbc.queryForObject("SELECT baseline_params FROM storefront_layout WHERE layout_id=?", String.class, layoutA));
        if (params.isTextual()) params = json.readTree(params.asText());
        assertEquals("F07_BASELINE_V2", params.path("ruleVersion").asText());
        assertEquals(77, params.path("k").asInt());
        assertEquals(40, params.path("candidateProducts").asInt());
        assertEquals("COUNT(DISTINCT transaction_id) DESC, product_id ASC", params.path("ordering").asText());
    }

    @Test
    void theBaselineCapAppliesOnlyToV2BaselinesSoHistoricalV1LayoutsStayValid() throws Exception {
        List<Integer> ranked = fortyProductSnapshot();
        Integer oldCapacity = layoutPolicy.getMaxProductsByZone().put("BASELINE", 35);
        try {
            long layoutA = createCampaign(List.of()).path("layoutAId").asLong();
            jdbc.update("""
                    INSERT INTO layout_placement(store_id,layout_id,utility_snapshot_id,recommendation_id,product_id,zone,block_no,position)
                    VALUES (?,?,?,NULL,?,'BASELINE',36,36)
                    """, storeId, layoutA, snapshotId, ranked.get(35));
            get("/api/layouts/" + layoutA, merchantToken).andExpect(status().isOk())
                    .andExpect(jsonPath("$.valid").value(false));
            jdbc.update("UPDATE storefront_layout SET baseline_params=? WHERE layout_id=?",
                    "{\"ruleVersion\":\"F07_BASELINE_V1\",\"ordering\":\"COUNT(DISTINCT transaction_id) DESC, product_id ASC\",\"score\":\"number of snapshot transactions containing each product\"}", layoutA);
            get("/api/layouts/" + layoutA, merchantToken).andExpect(status().isOk())
                    .andExpect(jsonPath("$.valid").value(true));
        } finally {
            if (oldCapacity == null) layoutPolicy.getMaxProductsByZone().remove("BASELINE");
            else layoutPolicy.getMaxProductsByZone().put("BASELINE", oldCapacity);
        }
    }

    @Test
    void priorityCoverageUsesFrozenWeightsAndHandlesEmptyLayoutsAndAnOversizedB() throws Exception {
        // The second product occurs in multiple matrix rows, but counts only once in a layout.
        setSnapshotWeight(products.get(1), "1.01");
        Integer oldCapacity = layoutPolicy.getMaxProductsByZone().put("BASELINE", 1);
        try {
            long bundle = recommendation(RecType.BUNDLE, List.of(products.get(0), products.get(1)),
                    ReviewStatus.APPROVED, true);
            JsonNode created = createCampaign(List.of());
            long layoutA = created.path("layoutAId").asLong();
            long layoutB = created.path("layoutBId").asLong();
            var empty = read(get("/api/layouts/" + layoutB + "/preview", merchantToken).andExpect(status().isOk()));
            assertTrue(empty.path("priorityCoverage").isNull());
            assertEquals(0, empty.path("priorityCoverageDenominator").asInt(-1));
            var a = read(get("/api/layouts/" + layoutA, merchantToken).andExpect(status().isOk()));
            assertCoverage(a, "1", 1);
            var b = read(put("/api/layouts/" + layoutB + "/placements", merchantToken, placements(1, bundle))
                    .andExpect(status().isOk()));
            assertCoverage(b, "0.5", 2);
            post("/api/layouts/" + layoutB + "/ready", merchantToken, "{\"expectedVersion\":2}")
                    .andExpect(status().isOk());
            var report = read(post("/api/campaigns/" + created.path("campaignId").asLong() + "/simulations",
                    merchantToken, simulationRequest(1, 1, 2, today.plusDays(2), today.plusDays(3)))
                    .andExpect(status().isCreated()));
            assertEquals(0, report.path("evaluationCount").asInt());
            assertTrue(report.path("assumptions").path("nExceedsBaseline").asBoolean());
            assertCoverage(report.path("layouts").get(0), "1", 1);
            assertCoverage(report.path("layouts").get(1), "0.5", 2);
            // Simulate inconsistent historical fixture data and verify the saved report stays frozen.
            long firstTransaction = jdbc.queryForObject("""
                    SELECT MIN(transaction_id) FROM utility_matrix_item WHERE snapshot_id=? AND product_id=?
                    """, Long.class, snapshotId, products.get(1));
            jdbc.update("""
                    UPDATE utility_matrix_item SET weight_value=1
                    WHERE snapshot_id=? AND product_id=? AND transaction_id=?
                    """, snapshotId, products.get(1), firstTransaction);
            var unavailable = read(get("/api/layouts/" + layoutB, merchantToken).andExpect(status().isOk()));
            assertTrue(unavailable.path("priorityCoverage").isNull());
            assertEquals(2, unavailable.path("priorityCoverageDenominator").asInt(-1));
            var savedReport = read(get("/api/campaign-reports/" + report.path("reportId").asLong(), merchantToken)
                    .andExpect(status().isOk()));
            assertCoverage(savedReport.path("layouts").get(1), "0.5", 2);
        } finally {
            if (oldCapacity == null) layoutPolicy.getMaxProductsByZone().remove("BASELINE");
            else layoutPolicy.getMaxProductsByZone().put("BASELINE", oldCapacity);
        }
    }

    private void setSnapshotWeight(int productId, String weight) {
        jdbc.update("UPDATE utility_matrix_item SET weight_value=? WHERE snapshot_id=? AND product_id=?",
                new BigDecimal(weight), snapshotId, productId);
    }

    private void assertCoverage(JsonNode layout, String expected, int count) {
        assertTrue(layout.path("priorityCoverage").isNumber());
        assertDecimal(new BigDecimal(expected), layout.path("priorityCoverage").decimalValue());
        assertEquals(count, layout.path("priorityCoverageDenominator").asInt(-1));
    }

    @Test
    void equalSizeSimulationComparesBWithTheTopNOfAAndReportsNAndTheSizeOfA() throws Exception {
        List<Integer> ranked = fortyProductSnapshot();
        setSnapshotWeight(ranked.get(0), "1.01");
        setSnapshotWeight(ranked.get(8), "1.02");
        long first = recommendation(RecType.BUNDLE, ranked.subList(22, 26), ReviewStatus.APPROVED, true);
        long second = recommendation(RecType.BUNDLE, ranked.subList(26, 30), ReviewStatus.APPROVED, true);
        JsonNode created = createCampaign(List.of(first, second));
        long campaignId = created.path("campaignId").asLong();
        long layoutB = created.path("layoutBId").asLong();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/layouts/{id}/ready", layoutB)
                        .header("Authorization", bearer(merchantToken)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":1}"))
                .andExpect(status().isOk());
        JsonNode viewB = read(get("/api/layouts/" + layoutB, merchantToken).andExpect(status().isOk()));
        assertEquals(8, viewB.path("equalSizeProductCount").asInt());
        assertDecimal(snapshotProductScore(ranked.subList(0, 8)), viewB.path("equalSizeBaselineScore").decimalValue());
        JsonNode viewA = read(get("/api/layouts/" + created.path("layoutAId").asLong(), merchantToken).andExpect(status().isOk()));
        assertTrue(viewA.path("equalSizeBaselineScore").isNull());
        assertTrue(viewA.path("equalSizeProductCount").isNull());
        assertCoverage(viewA, "0.05", 40);
        assertCoverage(viewB, "0", 8);

        // Evaluation: one basket holds only A's 9th product (in A, outside A's top 8), the other only A's 1st product.
        transaction(today.minusDays(1), List.of(ranked.get(8)), new String[] {"10.00"}, new String[] {"3.00"});
        transaction(today.minusDays(1), List.of(ranked.get(0)), new String[] {"10.00"}, new String[] {"4.00"});
        JsonNode report = read(post("/api/campaigns/" + campaignId + "/simulations", merchantToken,
                simulationRequest(1, 1, 1, today.minusDays(1), today)).andExpect(status().isCreated()));
        assertEquals("OFFLINE_REPLAY_V4", report.path("algorithmVersion").asText());
        JsonNode assumptions = report.path("assumptions");
        assertEquals("EQUAL_SIZE_TOP_N_OF_A", assumptions.path("comparisonMode").asText());
        assertEquals(8, assumptions.path("comparedProductCountN").asInt());
        assertEquals(40, assumptions.path("baselineProductCount").asInt());
        assertEquals(8, assumptions.path("baselineProductsCompared").asInt());
        assertEquals(77, assumptions.path("baselineK").asInt());
        assertFalse(assumptions.path("nExceedsBaseline").asBoolean());
        JsonNode reportA = report.path("layouts").get(0);
        assertEquals("A", reportA.path("role").asText());
        assertCoverage(reportA, "0.125", 8);
        assertCoverage(report.path("layouts").get(1), "0", 8);
        JsonNode stored = read(get("/api/campaign-reports/" + report.path("reportId").asLong(), merchantToken)
                .andExpect(status().isOk()));
        assertCoverage(stored.path("layouts").get(0), "0.125", 8);
        assertEquals(2, reportA.path("hitRate").path("denominator").asInt());
        assertEquals(1, reportA.path("hitRate").path("numerator").asInt(), "the 9th product of A is outside the equal-size prefix");
        assertEquals(0, report.path("layouts").get(1).path("hitRate").path("numerator").asInt());

        // A report stored by the V1 algorithm is read back exactly as stored.
        long reportId = report.path("reportId").asLong();
        String v1Assumptions = "{\"label\":\"simulated\",\"priorityCoverage\":\"N/A until the F03 priority coverage formula is confirmed.\"}";
        jdbc.update("UPDATE comparison_report SET algorithm_version='OFFLINE_REPLAY_V1',assumptions=? WHERE report_id=?", v1Assumptions, reportId);
        jdbc.update("UPDATE comparison_report_layout SET priority_coverage=NULL,priority_coverage_denominator=NULL WHERE report_id=?", reportId);
        JsonNode legacy = read(get("/api/campaign-reports/" + reportId, merchantToken).andExpect(status().isOk()));
        assertEquals("OFFLINE_REPLAY_V1", legacy.path("algorithmVersion").asText());
        assertEquals(json.readTree(v1Assumptions), legacy.path("assumptions"));
        assertTrue(legacy.path("layouts").get(0).path("priorityCoverage").isNull());
        assertTrue(legacy.path("layouts").get(0).path("priorityCoverageDenominator").isNull());
        assertEquals(1, legacy.path("layouts").get(0).path("hitRate").path("numerator").asInt(), "stored metrics are not recomputed");
    }

    private JsonNode publishKeepA() throws Exception {
        JsonNode created = createCampaign(List.of());
        long id = created.path("campaignId").asLong();
        JsonNode decision = read(put("/api/campaigns/" + id + "/decision", merchantToken,
                "{\"expectedVersion\":1,\"decision\":\"KEEP_A\"}").andExpect(status().isOk()));
        return read(post("/api/campaigns/" + id + "/publish", merchantToken,
                "{\"expectedVersion\":" + decision.path("version").asLong() + "}")
                .andExpect(status().isOk()));
    }

    private void activateAfter(CountDownLatch start, long id, long version) {
        try {
            assertTrue(start.await(5, TimeUnit.SECONDS));
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/campaigns/{id}/activate", id)
                            .header("Authorization", bearer(adminToken)).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"expectedVersion\":" + version + "}"))
                    .andExpect(status().isOk());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- DEC-20261130-04: a campaign is created from one COMPLETED Analysis (mining run) ----

    @Test
    void campaignIsCreatedFromACompletedAnalysisAndExposesItsProvenance() throws Exception {
        JsonNode created = createCampaign(List.of());
        assertEquals(runId, created.path("miningRunId").asLong());
        assertEquals(snapshotId, created.path("snapshotId").asInt());
        JsonNode analysis = created.path("analysis");
        assertEquals(runId, analysis.path("miningRunId").asLong());
        assertEquals(snapshotId, analysis.path("snapshotId").asInt());
        assertEquals("PERCENTAGE", analysis.path("minUtilMode").asText());
        assertDecimal(new BigDecimal("0.5"), analysis.path("minUtilValue").decimalValue());
        assertEquals(trainingDay.toString(), analysis.path("snapshotRangeStart").asText());
        assertEquals(trainingDay.toString(), analysis.path("snapshotRangeEnd").asText());
        assertFalse(analysis.path("completedAt").isNull());
        assertTrue(analysis.path("requestId").asLong() > 0);

        long campaignId = created.path("campaignId").asLong();
        assertEquals(runId, campaign(campaignId).path("miningRunId").asLong());
        assertEquals(runId, jdbc.queryForObject("SELECT source_mining_run_id FROM campaign WHERE campaign_id=?",
                Long.class, campaignId));
        JsonNode listed = read(get("/api/campaigns", merchantToken).andExpect(status().isOk()));
        assertEquals(runId, listed.path("items").get(0).path("miningRunId").asLong());
        // an explicit, matching snapshotId is accepted
        post("/api/campaigns", merchantToken, "{\"name\":\"with snapshot\",\"miningRunId\":" + runId
                + ",\"snapshotId\":" + snapshotId + ",\"recommendationIds\":[]}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.miningRunId").value(runId));
    }

    @Test
    void creationRejectsMissingUnknownIncompleteCrossStoreAndMismatchedAnalysis() throws Exception {
        post("/api/campaigns", merchantToken, "{\"name\":\"legacy body\",\"snapshotId\":" + snapshotId
                + ",\"recommendationIds\":[]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MINING_RUN_REQUIRED"));
        post("/api/campaigns", merchantToken, "{\"name\":\"unknown\",\"miningRunId\":987654321,\"recommendationIds\":[]}")
                .andExpect(status().isNotFound());

        int foreignSnapshot = foreignSnapshot();
        long foreignRun = miningRun(foreignStoreId, foreignSnapshot, "COMPLETED");
        post("/api/campaigns", merchantToken, "{\"name\":\"foreign\",\"miningRunId\":" + foreignRun
                + ",\"recommendationIds\":[]}").andExpect(status().isNotFound());

        for (String runStatus : List.of("RUNNING", "FAILED", "PENDING", "TIMED_OUT")) {
            long incomplete = miningRun(snapshotId, runStatus);
            post("/api/campaigns", merchantToken, "{\"name\":\"incomplete\",\"miningRunId\":" + incomplete
                    + ",\"recommendationIds\":[]}")
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ANALYSIS_NOT_COMPLETED"));
        }

        int failedSnapshot = failedSnapshot();
        long onFailedSnapshot = miningRun(failedSnapshot, "COMPLETED");
        post("/api/campaigns", merchantToken, "{\"name\":\"bad snapshot\",\"miningRunId\":" + onFailedSnapshot
                + ",\"recommendationIds\":[]}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ANALYSIS_SNAPSHOT_NOT_READY"));

        post("/api/campaigns", merchantToken, "{\"name\":\"mismatch\",\"miningRunId\":" + runId
                + ",\"snapshotId\":" + failedSnapshot + ",\"recommendationIds\":[]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("ANALYSIS_SNAPSHOT_MISMATCH"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM campaign WHERE store_id=?", Integer.class, storeId));
    }

    @Test
    void twoAnalysesOnOneSnapshotOnlyOfferAndAcceptTheirOwnApprovedRecommendations() throws Exception {
        long otherRun = miningRun(snapshotId, "COMPLETED");
        long own = recommendation(RecType.BUNDLE, List.of(products.get(0), products.get(1)), ReviewStatus.APPROVED, true);
        long other = recommendation(RecType.BUNDLE, List.of(products.get(1), products.get(2)), ReviewStatus.APPROVED, true,
                otherRun);
        long shared = recommendation(RecType.BUNDLE, List.of(products.get(0), products.get(2)), ReviewStatus.APPROVED, true);
        linkToRun(shared, otherRun);
        long unsourced = recommendation(RecType.BANNER, List.of(products.get(2)), ReviewStatus.APPROVED, true, null);
        long pending = recommendation(RecType.FBT, List.of(products.get(0), products.get(2)), ReviewStatus.PENDING_REVIEW, false);

        assertEquals(java.util.Set.of(own, shared), optionIds("miningRunId", runId));
        assertEquals(java.util.Set.of(other, shared), optionIds("miningRunId", otherRun));
        assertEquals(java.util.Set.of(own, other, shared, unsourced), optionIds("snapshotId", snapshotId)); // legacy listing
        assertEquals(java.util.Set.of(own, shared), optionIds2(runId, snapshotId));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/layouts/recommendations")
                .header("Authorization", bearer(merchantToken)))
                .andExpect(status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/layouts/recommendations")
                .param("miningRunId", String.valueOf(runId)).param("snapshotId", String.valueOf(snapshotId + 1000))
                .header("Authorization", bearer(merchantToken)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("ANALYSIS_SNAPSHOT_MISMATCH"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/layouts/recommendations")
                .param("miningRunId", "987654321").header("Authorization", bearer(merchantToken)))
                .andExpect(status().isNotFound());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/layouts/recommendations")
                .param("miningRunId", String.valueOf(runId)).header("Authorization", bearer(foreignToken)))
                .andExpect(status().isNotFound());

        // creation: another run's recommendation and an unsourced one are rejected, own and shared are accepted
        for (long rejected : List.of(other, unsourced)) {
            post("/api/campaigns", merchantToken, "{\"name\":\"x\",\"miningRunId\":" + runId
                    + ",\"recommendationIds\":[" + rejected + "]}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("RECOMMENDATION_NOT_FROM_ANALYSIS"));
        }
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM campaign WHERE store_id=?", Integer.class, storeId));
        post("/api/campaigns", merchantToken, "{\"name\":\"shared\",\"miningRunId\":" + otherRun
                + ",\"recommendationIds\":[" + shared + "]}").andExpect(status().isCreated());

        // saving placements: same rule on every later save
        JsonNode created = createCampaign(List.of(own));
        long layoutB = created.path("layoutBId").asLong();
        put("/api/layouts/" + layoutB + "/placements", merchantToken, placements(1, other))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("RECOMMENDATION_NOT_FROM_ANALYSIS"));
        put("/api/layouts/" + layoutB + "/placements", merchantToken, placements(1, own))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        put("/api/layouts/" + layoutB + "/placements", merchantToken, placements(2, shared))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(3));
        // a manual placement needs no source run (DEC-20261125-01)
        put("/api/layouts/" + layoutB + "/placements", merchantToken, placementRequest(3,
                new int[] {products.get(2)}, new String[] {"BANNER"}, new int[] {1}, new int[] {1}, new Long[] {null}))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(4));
        assertFalse(optionIds("miningRunId", runId).contains(pending));
    }

    @Test
    void markReadyPublishAndActivateRefuseARecommendationThatNoLongerBelongsToTheSelectedAnalysis() throws Exception {
        long own = recommendation(RecType.BUNDLE, List.of(products.get(0), products.get(1)), ReviewStatus.APPROVED, true);
        for (String step : List.of("ready", "publish")) {
            JsonNode created = createCampaign(List.of(own));
            long campaignId = created.path("campaignId").asLong();
            long layoutB = created.path("layoutBId").asLong();
            put("/api/layouts/" + layoutB + "/placements", merchantToken, placements(1, own)).andExpect(status().isOk());
            if (step.equals("publish")) {
                post("/api/layouts/" + layoutB + "/ready", merchantToken, "{\"expectedVersion\":2}").andExpect(status().isOk());
                JsonNode decision = read(put("/api/campaigns/" + campaignId + "/decision", merchantToken,
                        "{\"expectedVersion\":1,\"decision\":\"CHOOSE_B\"}").andExpect(status().isOk()));
                jdbc.update("DELETE FROM recommendation_source WHERE recommendation_id=?", own);
                get("/api/layouts/" + layoutB, merchantToken).andExpect(jsonPath("$.valid").value(false));
                post("/api/campaigns/" + campaignId + "/publish", merchantToken,
                        "{\"expectedVersion\":" + decision.path("version").asLong() + "}").andExpect(status().isConflict());
            } else {
                jdbc.update("DELETE FROM recommendation_source WHERE recommendation_id=?", own);
                post("/api/layouts/" + layoutB + "/ready", merchantToken, "{\"expectedVersion\":2}")
                        .andExpect(status().isConflict());
            }
            linkToRun(own, runId); // restore for the next loop iteration
        }
    }

    @Test
    void legacyCampaignWithoutASourceAnalysisKeepsTheSnapshotScopedBehaviour() throws Exception {
        long otherRun = miningRun(snapshotId, "COMPLETED");
        long fromOther = recommendation(RecType.BUNDLE, List.of(products.get(0), products.get(1)), ReviewStatus.APPROVED, true,
                otherRun);
        JsonNode created = createCampaign(List.of());
        long campaignId = created.path("campaignId").asLong();
        long layoutB = created.path("layoutBId").asLong();
        jdbc.update("UPDATE campaign SET source_mining_run_id=NULL WHERE campaign_id=?", campaignId); // simulate a pre-V35 row

        JsonNode legacy = campaign(campaignId);
        assertTrue(legacy.has("miningRunId") && legacy.path("miningRunId").isNull());
        assertTrue(legacy.has("analysis") && legacy.path("analysis").isNull());
        assertEquals(snapshotId, legacy.path("snapshotId").asInt());
        JsonNode listed = read(get("/api/campaigns", merchantToken).andExpect(status().isOk()));
        assertTrue(listed.path("items").get(0).path("miningRunId").isNull());
        // old rule: any APPROVED same-snapshot recommendation can still be placed and the layout can be marked ready
        put("/api/layouts/" + layoutB + "/placements", merchantToken, placements(1, fromOther)).andExpect(status().isOk());
        post("/api/layouts/" + layoutB + "/ready", merchantToken, "{\"expectedVersion\":2}").andExpect(status().isOk());
        get("/api/layouts/" + layoutB, merchantToken).andExpect(jsonPath("$.valid").value(true));
        get("/api/campaigns/" + campaignId + "/reports", merchantToken).andExpect(status().isOk());
    }

    @Test
    void analysisListShowsOnlyOwnCompletedAnalysesWithApprovedRecommendationCounts() throws Exception {
        long second = miningRun(snapshotId, "COMPLETED");
        miningRun(snapshotId, "FAILED");
        miningRun(snapshotId, "RUNNING");
        recommendation(RecType.BUNDLE, List.of(products.get(0), products.get(1)), ReviewStatus.APPROVED, true);
        recommendation(RecType.BANNER, List.of(products.get(2)), ReviewStatus.APPROVED, true);
        recommendation(RecType.FBT, List.of(products.get(0), products.get(2)), ReviewStatus.PENDING_REVIEW, false);
        miningRun(foreignStoreId, foreignSnapshot(), "COMPLETED");

        JsonNode page = read(get("/api/layouts/analyses", merchantToken).andExpect(status().isOk()));
        assertEquals(2, page.path("totalElements").asInt());
        JsonNode newest = page.path("items").get(0);
        assertEquals(second, newest.path("miningRunId").asLong()); // newest first
        assertEquals(0, newest.path("approvedRecommendationCount").asInt());
        JsonNode oldest = page.path("items").get(1);
        assertEquals(runId, oldest.path("miningRunId").asLong());
        assertEquals(2, oldest.path("approvedRecommendationCount").asInt());
        assertEquals(snapshotId, oldest.path("snapshotId").asInt());
        assertEquals("PERCENTAGE", oldest.path("minUtilMode").asText());
        assertEquals(trainingDay.toString(), oldest.path("snapshotRangeStart").asText());
        get("/api/layouts/analyses", token("END_CUSTOMER", null)).andExpect(status().isForbidden());
        get("/api/layouts/analyses", foreignToken).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
    }

    private java.util.Set<Long> optionIds(String param, Number value) throws Exception {
        JsonNode page = read(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/layouts/recommendations").param(param, String.valueOf(value))
                .param("pageSize", "100").header("Authorization", bearer(merchantToken))).andExpect(status().isOk()));
        var ids = new java.util.HashSet<Long>();
        page.path("items").forEach(item -> ids.add(item.path("recommendationId").asLong()));
        return ids;
    }

    private java.util.Set<Long> optionIds2(long run, int snapshot) throws Exception {
        JsonNode page = read(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/layouts/recommendations").param("miningRunId", String.valueOf(run))
                .param("snapshotId", String.valueOf(snapshot)).param("pageSize", "100")
                .header("Authorization", bearer(merchantToken))).andExpect(status().isOk()));
        var ids = new java.util.HashSet<Long>();
        page.path("items").forEach(item -> ids.add(item.path("recommendationId").asLong()));
        return ids;
    }

    private int foreignSnapshot() {
        return insertSnapshot(foreignStoreId, "READY");
    }

    private int failedSnapshot() {
        return insertSnapshot(storeId, "FAILED");
    }

    private int insertSnapshot(int store, String snapshotStatus) {
        jdbc.update("INSERT INTO utility_snapshot(store_id,created_by,range_start,range_end,as_of_date,config_snapshot,source_hash,"
                + "matrix_hash,total_weighted_utility,rounding_scale,status) VALUES (?,?,?,?,?,'{}',?,?,0,6,?)",
                store, merchantUserId, trainingDay, trainingDay, trainingDay, UUID.randomUUID().toString().replace("-", "") + "a".repeat(32),
                UUID.randomUUID().toString().replace("-", "") + "b".repeat(32), snapshotStatus);
        return jdbc.queryForObject("SELECT MAX(snapshot_id) FROM utility_snapshot", Integer.class);
    }

    private JsonNode createCampaign(List<Long> recommendationIds) throws Exception {
        return read(post("/api/campaigns", merchantToken, json.writeValueAsString(java.util.Map.of(
                "name", "F07 " + UUID.randomUUID(), "miningRunId", runId,
                "recommendationIds", recommendationIds)))
                .andExpect(status().isCreated()));
    }

    private JsonNode createProductPromotion(long campaignId, long layoutId, int productId,
            String percent) throws Exception {
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("type", "PRODUCT");
        body.put("productId", productId);
        body.put("layoutId", layoutId);
        body.put("blockNo", 1);
        body.put("discountType", "PERCENT");
        body.put("discountValue", new BigDecimal(percent));
        body.put("startsAt", Instant.now().minusSeconds(60).toString());
        body.put("endsAt", Instant.now().plusSeconds(3600).toString());
        body.put("allowBelowCost", true);
        body.put("belowCostReason", "PO-approved clearance test");
        return read(post("/api/campaigns/" + campaignId + "/promotions", merchantToken,
                json.writeValueAsString(body)).andExpect(status().isCreated()));
    }

    private JsonNode campaign(long id) throws Exception {
        return read(get("/api/campaigns/" + id, merchantToken).andExpect(status().isOk()));
    }

    private long recommendation(RecType type, List<Integer> productIds, ReviewStatus status, boolean ready) {
        return recommendation(type, productIds, status, ready, runId);
    }

    /** {@code sourceRun == null} inserts a recommendation without any recommendation_source row. */
    private long recommendation(RecType type, List<Integer> productIds, ReviewStatus status, boolean ready,
            Long sourceRun) {
        String identity = UUID.randomUUID().toString().replace("-", "") + "a".repeat(32);
        Integer anchor = type == RecType.CROSS_SELL ? productIds.get(0) : null;
        Integer reviewer = status == ReviewStatus.APPROVED ? merchantUserId : null;
        Timestamp reviewedAt = reviewer == null ? null : Timestamp.from(java.time.Instant.now());
        String reviewReason = reviewer == null ? null : "test review";
        jdbc.update("""
                INSERT INTO recommendation(store_id,utility_snapshot_id,identity_hash,canonical_key,type,
                    utility,rule_version,policy_version,policy_snapshot,evidence,generation_eligibility,
                    explanation,review_status,version,created_by,reviewed_by,reviewed_at,review_reason,anchor_product_id)
                VALUES (?,?,?,?,?,999999.000000,'F06_TEST',1,'{}','{}','{}','[]',?,2,?,?,?,?,?)
                """, storeId, snapshotId, identity, String.join(",", productIds.stream().map(String::valueOf).toList()),
                type.name(), status.name(), merchantUserId, reviewer, reviewedAt, reviewReason, anchor);
        long id = jdbc.queryForObject("SELECT MAX(recommendation_id) FROM recommendation", Long.class);
        for (Integer product : productIds) {
            jdbc.update("INSERT INTO recommendation_item(recommendation_id,store_id,product_id) VALUES (?,?,?)",
                    id, storeId, product);
        }
        when(recommendations.get(any(Jwt.class), eq(id)))
                .thenReturn(recommendationView(id, type, productIds, status, ready));
        if (sourceRun != null) linkToRun(id, sourceRun);
        return id;
    }

    /** Adds a recommendation_source row (with its own pattern) so the recommendation also comes from {@code run}. */
    private void linkToRun(long recommendationId, long run) {
        String key = "t" + UUID.randomUUID().toString().replace("-", "");
        jdbc.update("INSERT INTO high_utility_pattern(store_id,run_id,canonical_key,canonical_hash,utility,utility_spmf,pattern_size) "
                + "VALUES (?,?,?,?,1,1,1)", storeId, run, key, UUID.randomUUID().toString().replace("-", "") + "e".repeat(32));
        long pattern = jdbc.queryForObject("SELECT MAX(pattern_id) FROM high_utility_pattern", Long.class);
        jdbc.update("INSERT INTO recommendation_source(recommendation_id,store_id,run_id,pattern_id,provenance) "
                + "VALUES (?,?,?,?,'{}')", recommendationId, storeId, run, pattern);
    }

    private long miningRun(int snapshot, String runStatus) {
        return miningRun(storeId, snapshot, runStatus);
    }

    private long miningRun(int store, int snapshot, String runStatus) {
        String requestStatus = switch (runStatus) { case "COMPLETED" -> "COMPLETED"; case "FAILED" -> "FAILED"; default -> "RUNNING"; };
        int actor = jdbc.queryForObject("SELECT MIN(created_by) FROM utility_snapshot WHERE snapshot_id=?", Integer.class, snapshot);
        jdbc.update("INSERT INTO mining_request(store_id,requested_by,utility_snapshot_id,request_key,payload_hash,algorithms,"
                + "min_util_mode,min_util_value,min_util_spmf,input_snapshot_hash,frozen_input,utility_config_snapshot,status,"
                + "comparison_status) VALUES (?,?,?,?,?,'HUI_MINER','PERCENTAGE',0.5,1,?,'{}','{}',?,'NOT_REQUESTED')",
                store, actor, snapshot, UUID.randomUUID().toString(), "c".repeat(64), "d".repeat(64), requestStatus);
        long request = jdbc.queryForObject("SELECT MAX(request_id) FROM mining_request", Long.class);
        jdbc.update("INSERT INTO mining_run(store_id,request_id,algorithm,library_version,conversion_version,memory_method,"
                + "runtime_method,status,completed_at,itemset_count) VALUES (?,?,'HUI_MINER','SPMF_2.67a','TEST','test','test',?,"
                + "CASE WHEN ?='COMPLETED' THEN CURRENT_TIMESTAMP END,1)", store, request, runStatus, runStatus);
        return jdbc.queryForObject("SELECT MAX(run_id) FROM mining_run", Long.class);
    }

    private void setRecommendation(long id, ReviewStatus status, boolean ready) {
        when(recommendations.get(any(Jwt.class), eq(id))).thenReturn(recommendationView(id, RecType.BUNDLE,
                List.of(products.get(0), products.get(1)), status, ready));
    }

    private RecView recommendationView(long id, RecType type, List<Integer> productIds,
            ReviewStatus reviewStatus, boolean ready) {
        boolean approved = reviewStatus == ReviewStatus.APPROVED;
        return new RecView(id, storeId, snapshotId, type, productIds,
                type == RecType.CROSS_SELL ? productIds.get(0) : null,
                new BigDecimal("999999.000000"), reviewStatus, 2L, "F06_TEST",
                null, null, null, null, false, ready, List.of(), List.of(), List.of(),
                approved ? merchantUserId : null, approved ? Instant.now() : null,
                approved ? "test review" : null, Instant.now(), null, false, List.of(), null, null);
    }

    private BigDecimal snapshotProductScore(List<Integer> productIds) {
        String placeholders = String.join(",", java.util.Collections.nCopies(productIds.size(), "?"));
        return jdbc.queryForObject("SELECT SUM(weighted_utility) FROM utility_matrix_item "
                + "WHERE snapshot_id=? AND product_id IN (" + placeholders + ")", BigDecimal.class,
                prepend(snapshotId, productIds));
    }

    private Object[] prepend(int first, List<Integer> rest) {
        Object[] values = new Object[rest.size() + 1];
        values[0] = first;
        for (int i = 0; i < rest.size(); i++) values[i + 1] = rest.get(i);
        return values;
    }

    private int createSnapshot() throws Exception {
        JsonNode response = read(post("/api/utility/snapshots", merchantToken, json.writeValueAsString(java.util.Map.of(
                "rangeStart", trainingDay, "rangeEnd", trainingDay, "asOfDate", trainingDay)))
                .andExpect(status().isCreated()));
        return response.path("snapshotId").asInt();
    }

    private int store(String name) {
        jdbc.update("INSERT INTO store(name) VALUES (?)", name + " " + UUID.randomUUID());
        return jdbc.queryForObject("SELECT MAX(store_id) FROM store", Integer.class);
    }

    private String token(String role, Integer scope) throws Exception {
        var user = users.createPendingUser("F07 Test", UUID.randomUUID() + "@example.test",
                role, scope, null, null);
        jdbc.update("UPDATE app_user SET status='ACTIVE',email_verified_at=CURRENT_TIMESTAMP WHERE user_id=?", user.id());
        if ("MERCHANDISER".equals(role) && scope != null && scope == storeId) merchantUserId = user.id();
        if ("STORE_ADMIN".equals(role) && scope != null && scope == storeId) adminUserId = user.id();
        return auth.token(users.findById(user.id())).accessToken();
    }

    private int transaction(LocalDate day, List<Integer> productIds, String[] prices, String[] costs) {
        String orderId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO sales_transaction(store_id,source_system,source_order_id,occurred_at,status,
                    f03_eligible,total_amount,content_sha256)
                VALUES (?,'F07_TEST',?,?,'COMPLETED',TRUE,100,?)
                """, storeId, orderId, Timestamp.valueOf(day.atStartOfDay().plusHours(12)),
                "a".repeat(64));
        int transactionId = jdbc.queryForObject("""
                SELECT transaction_id FROM sales_transaction WHERE store_id=? AND source_order_id=?
                """, Integer.class, storeId, orderId);
        for (int i = 0; i < productIds.size(); i++) {
            jdbc.update("""
                    INSERT INTO transaction_item(store_id,transaction_id,product_id,quantity,unit_price,unit_cost)
                    VALUES (?,?,?,1,?,?)
                    """, storeId, transactionId, productIds.get(i), new BigDecimal(prices[i]), new BigDecimal(costs[i]));
        }
        return transactionId;
    }

    private int transactionIdFor(LocalDate date) {
        return jdbc.queryForObject("""
                SELECT t.transaction_id FROM sales_transaction t
                WHERE t.store_id=? AND t.source_system='F07_TEST' AND DATE(t.occurred_at)=?
                ORDER BY t.transaction_id LIMIT 1
                """, Integer.class, storeId, java.sql.Date.valueOf(date));
    }

    private String placements(long version, long... recommendationIds) {
        var counts = new java.util.HashMap<String, Integer>();
        var positions = new java.util.HashMap<String, Integer>();
        var items = new ArrayList<String>();
        for (long recommendationId : recommendationIds) {
            String zone = jdbc.queryForObject("SELECT type FROM recommendation WHERE recommendation_id=?",
                    String.class, recommendationId);
            int blockNo = counts.merge(zone, 1, Integer::sum);
            List<Integer> productIds = jdbc.query(
                    "SELECT product_id FROM recommendation_item WHERE recommendation_id=? ORDER BY product_id",
                    (rs, row) -> rs.getInt(1), recommendationId);
            int position = positions.getOrDefault(zone, 0) + 1;
            positions.put(zone, position + productIds.size() - 1);
            for (int i = 0; i < productIds.size(); i++) {
                items.add("{\"productId\":" + productIds.get(i) + ",\"zone\":\"" + zone
                        + "\",\"blockNo\":" + blockNo + ",\"position\":" + (position + i)
                        + ",\"sourceRecommendationId\":" + recommendationId + "}");
            }
        }
        return "{\"expectedVersion\":" + version + ",\"placements\":["
                + String.join(",", items) + "]}";
    }

    private static String placementRequest(long version, int[] productIds, String[] zones,
            int[] blockNos, int[] positions, Long[] sourceRecommendationIds) {
        var items = new ArrayList<String>();
        for (int i = 0; i < productIds.length; i++) {
            items.add("{\"productId\":" + productIds[i] + ",\"zone\":\"" + zones[i]
                    + "\",\"blockNo\":" + blockNos[i] + ",\"position\":" + positions[i]
                    + ",\"sourceRecommendationId\":"
                    + (sourceRecommendationIds[i] == null ? "null" : sourceRecommendationIds[i]) + "}");
        }
        return "{\"expectedVersion\":" + version + ",\"placements\":["
                + String.join(",", items) + "]}";
    }

    private static String simulationRequest(long campaignVersion, long versionA, long versionB,
            LocalDate start, LocalDate end) {
        return "{\"expectedCampaignVersion\":" + campaignVersion + ",\"expectedLayoutAVersion\":" + versionA
                + ",\"expectedLayoutBVersion\":" + versionB + ",\"rangeStart\":\"" + start
                + "\",\"rangeEnd\":\"" + end + "\"}";
    }

    private String rejectionRequest(long version, String feedback) throws Exception {
        return json.writeValueAsString(java.util.Map.of("expectedVersion", version, "feedback", feedback));
    }

    private ResultActions get(String path, String token) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                .header("Authorization", bearer(token)));
    }

    private ResultActions post(String path, String token, String body) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                .header("Authorization", bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions put(String path, String token, String body) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
                .header("Authorization", bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode read(ResultActions actions) throws Exception {
        return json.readTree(actions.andReturn().getResponse().getContentAsString());
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    private static void assertDecimal(BigDecimal expected, BigDecimal actual) {
        assertEquals(0, expected.compareTo(actual));
    }
}
