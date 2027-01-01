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
        "spring.datasource.url=jdbc:h2:mem:f09personal;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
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
class PersonalisationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired vn.edu.fpt.paspm.auth.AuthService auth;
    @Autowired ObjectMapper json;
    @Autowired StorefrontRepository storefronts;
    @Autowired vn.edu.fpt.paspm.storefront.personalisation.SuggestionRepository suggestions;
    @Autowired InteractionKeys interactionKeys;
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
                actor, approved ? actor : null, approved ? java.sql.Timestamp.from(java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)) : null,
                approved ? "approved for test" : null);
        long recommendationId = jdbc.queryForObject(
                "SELECT MAX(recommendation_id) FROM recommendation WHERE store_id=?", Long.class, store);
        for (Integer product : productIds) {
            jdbc.update("INSERT INTO recommendation_item(recommendation_id,store_id,product_id) VALUES (?,?,?)",
                    recommendationId, store, product);
        }
        return recommendationId;
    }

    private long activeLayout(int store, int snapshot, int actor, Integer... combo) {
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
        jdbc.update("""
                INSERT INTO storefront_layout_revision(store_id,layout_id,version,placements_json,content_sha256,created_by)
                VALUES (?,?,1,?,?,?)
                """, store, layoutB, json.valueToTree(java.util.Arrays.stream(combo).map(id -> java.util.Map.of(
                        "zone", "BUNDLE", "blockNo", 1, "productId", id)).toList()).toString(), "c".repeat(64), actor);
        return layoutB;
    }
    private long miningRun(int store, int snapshot, String runStatus) {
        String requestStatus = switch (runStatus) { case "COMPLETED" -> "COMPLETED"; case "FAILED" -> "FAILED"; default -> "RUNNING"; };
        int actor = jdbc.queryForObject("SELECT MIN(created_by) FROM utility_snapshot WHERE snapshot_id=?", Integer.class, snapshot);
        jdbc.update("INSERT INTO mining_request(store_id,requested_by,utility_snapshot_id,request_key,payload_hash,algorithms,"
                + "min_util_mode,min_util_value,min_util_spmf,input_snapshot_hash,frozen_input,utility_config_snapshot,status,"
                + "comparison_status) VALUES (?,?,?,?,?,'EFIM','PERCENTAGE',0.5,1,?,'{}','{}',?,'NOT_REQUESTED')",
                store, actor, snapshot, UUID.randomUUID().toString(), "c".repeat(64), "d".repeat(64), requestStatus);
        long request = jdbc.queryForObject("SELECT MAX(request_id) FROM mining_request", Long.class);
        jdbc.update("INSERT INTO mining_run(store_id,request_id,algorithm,library_version,conversion_version,memory_method,"
                + "runtime_method,status,completed_at,itemset_count) VALUES (?,?,'EFIM','SPMF_2.67a','TEST','test','test',?,"
                + "CASE WHEN ?='COMPLETED' THEN CURRENT_TIMESTAMP END,1)", store, request, runStatus, runStatus);
        return jdbc.queryForObject("SELECT MAX(run_id) FROM mining_run", Long.class);
    }

    @Test void publicContractAndGroupProvenance() throws Exception {
        int store=store("Grocery",true), actor=user("MERCHANDISER",store), snap=snapshot(store,actor);
        String path="/api/storefront/"+slug(store)+"/suggestions";
        int x=product(store,"Coffee",false,"ACTIVE",null,null);
        int y=product(store,"Milk",false,"ACTIVE",null,null);
        int z=product(store,"Ice",false,"ACTIVE",null,null);
        int foreign=product(store("Other",true),"Other",false,"ACTIVE",null,null);
        batch(y,10,"ACTIVE",null);
        String body="{\"viewedProductIds\":["+x+","+foreign+",999999]}";
        mvc.perform(post(path).contentType("application/json").content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.forYou").isEmpty()).andExpect(jsonPath("$.buyAgain").isEmpty());
        for(String bad : List.of("{}", "{\"viewedProductIds\":[1,2,3,4,5,6,7,8,9,10,11]}",
                "{\"viewedProductIds\":[1.5]}", "{\"viewedProductIds\":[\"1\"]}", "{\"viewedProductIds\":[null]}",
                "{\"viewedProductIds\":[],\"customerId\":1}"))
            mvc.perform(post(path).contentType("application/json").content(bad)).andExpect(status().isBadRequest());
        mvc.perform(post(path).header("Authorization","Bearer "+auth.token(users.findById(actor)).accessToken())
                .contentType("application/json").content(body)).andExpect(status().isForbidden());
        long selected = activeLayout(store,snap,actor,x,y);
        long run=miningRun(store,snap,"COMPLETED");
        long rec=recommendation(store,snap,actor,"BUNDLE",List.of(x,y,z),true);
        jdbc.update("INSERT INTO high_utility_pattern(store_id,run_id,canonical_key,canonical_hash,utility,utility_spmf,pattern_size) VALUES (?,?,'abc',?,10,10,3)",
                store,run,"a".repeat(64));
        jdbc.update("INSERT INTO recommendation_source(store_id,recommendation_id,run_id,pattern_id,provenance) SELECT store_id,?,run_id,pattern_id,'{}' FROM high_utility_pattern WHERE run_id=?",rec,run);
        jdbc.update("UPDATE campaign SET source_mining_run_id=?,published_at=CURRENT_TIMESTAMP WHERE store_id=?",run,store);
        jdbc.update("UPDATE campaign SET personalisation_enabled=FALSE,buy_again_enabled=FALSE WHERE store_id=?",store);
        mvc.perform(post(path).contentType("application/json").content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.forYou.length()").value(1))
                .andExpect(jsonPath("$.forYou[0].reason").value("Picked by the store to go with Coffee"))
                .andExpect(jsonPath("$.forYou[0].reasonType").value("STORE_PICK"))
                .andExpect(jsonPath("$.forYou[0].reasonName").value("Coffee"));
        jdbc.update("INSERT INTO recommendation_analysis(store_id,recommendation_id,group_hash,label,metrics,summary) VALUES (?,?,?,'HYBRID',?,'[]')",
                store,rec,"c".repeat(64),"{\"supportCount\":5}");
        mvc.perform(post(path).contentType("application/json").content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.forYou[0].product.productId").value(y))
                .andExpect(jsonPath("$.forYou[0].reason").value("Bought together with Coffee"))
                .andExpect(jsonPath("$.forYou[0].reasonType").value("BOUGHT_TOGETHER"))
                .andExpect(jsonPath("$.forYou[0].reasonName").value("Coffee"))
                .andExpect(jsonPath("$.forYou[0].reasonCategory").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.forYou[0].reasonCount").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.forYou[0].product.costPrice").doesNotExist());
        String key = json.readTree(mvc.perform(post(path).contentType("application/json").content(body))
                .andReturn().getResponse().getContentAsString()).at("/forYou/0/interactionKey").asText();
        assertFalse(key.isEmpty());
        String events=path.replace("suggestions","interactions");
        var click = new java.util.HashMap<String,Object>();
        click.put("interactionId",UUID.randomUUID().toString());
        click.put("interactionKey",key);
        click.put("eventType","CLICK");
        click.put("productId",x);
        mvc.perform(post(events).contentType("application/json").content(json.writeValueAsString(click)))
                .andExpect(status().isNotFound());
        click.put("productId",y);
        for(int retry=0;retry<2;retry++)
            mvc.perform(post(events).contentType("application/json").content(json.writeValueAsString(click)))
                    .andExpect(status().isNoContent());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM storefront_event WHERE store_id=? AND block_type='FOR_YOU' AND cart_id IS NULL AND block_no IS NULL",Integer.class,store));
        long campaign = jdbc.queryForObject("SELECT campaign_id FROM campaign WHERE store_id=?",Long.class,store);
        String admin = auth.token(users.findById(user("STORE_ADMIN",store))).accessToken();
        mvc.perform(get("/api/dashboard/campaigns/"+campaign+"/analytics").header("Authorization","Bearer "+admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.suggestionBreakdown[0].clicks").value(1))
                .andExpect(jsonPath("$.suggestionBreakdown[1].clicks").value(0));
        jdbc.update("UPDATE campaign SET status='ENDED' WHERE store_id=?",store);
        mvc.perform(get("/api/dashboard/campaigns/"+campaign+"/analytics").header("Authorization","Bearer "+admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.suggestionBreakdown[0].clicks").value(1));
        jdbc.update("UPDATE campaign SET status='ACTIVE' WHERE store_id=?",store);
        int otherCoffee = product(store,"Filter coffee",false,"ACTIVE",null,null);
        product(store,"Bread",false,"ACTIVE",null,null);
        jdbc.update("INSERT INTO category(store_id,name,status) VALUES (?, 'Coffee','ACTIVE')",store);
        jdbc.update("UPDATE product SET category_id=(SELECT category_id FROM category WHERE store_id=?) WHERE product_id IN (?,?)",
                store,x,otherCoffee);
        String related = json.writeValueAsString(java.util.Map.of("viewedProductIds", List.of(otherCoffee)));
        mvc.perform(post(path).contentType("application/json").content(related))
                .andExpect(jsonPath("$.forYou").isEmpty());
        batch(x,5,"ACTIVE",null);
        mvc.perform(post(path).contentType("application/json").content(related))
                .andExpect(jsonPath("$.forYou[0].level").value(2))
                .andExpect(jsonPath("$.forYou[0].reason").value("Bought together with Coffee, another Coffee product"))
                .andExpect(jsonPath("$.forYou[0].reasonCategory").value("Coffee"))
                .andExpect(jsonPath("$.forYou[1].level").value(3))
                .andExpect(jsonPath("$.forYou[1].reasonType").value("SAME_CATEGORY"))
                .andExpect(jsonPath("$.forYou[1].reasonName").value("Coffee"));
        int shopper = user("END_CUSTOMER",null);
        String bearer = "Bearer " + auth.token(users.findById(shopper)).accessToken();
        String base = "/api/storefront/" + slug(store);
        jdbc.update("INSERT INTO shopping_cart(store_id,customer_user_id) VALUES (?,?)",store,shopper);
        jdbc.update("INSERT INTO shopping_cart_item(store_id,cart_id,product_id,quantity) SELECT store_id,cart_id,?,1 FROM shopping_cart WHERE store_id=?",otherCoffee,store);
        String detail = base + "/products/" + otherCoffee + "/related-products";
        String cartPath = base + "/cart/related-products";
        for (String fallback : List.of(detail, cartPath, base + "/products/" + x + "/related-products")) {
            mvc.perform(get(fallback).header("Authorization",bearer)).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].productId").value(y)).andExpect(jsonPath("$[0].interactionKey").doesNotExist());
        }
        jdbc.update("UPDATE shopping_cart_item SET product_id=? WHERE store_id=?",x,store);
        mvc.perform(get(cartPath).header("Authorization",bearer)).andExpect(jsonPath("$[0].productId").value(y));
        // A placed group cannot supply a direct cart fallback, even though cart ignores combos.
        for (int id : List.of(x, y)) {
            jdbc.update("""
                    INSERT INTO layout_placement(store_id,layout_id,utility_snapshot_id,recommendation_id,
                        product_id,zone,block_no,position) VALUES (?,?,?,?,?,'BUNDLE',1,?)
                    """, store, selected, snap, rec, id, id == x ? 1 : 2);
        }
        mvc.perform(get(cartPath).header("Authorization", bearer)).andExpect(jsonPath("$").isEmpty());
        jdbc.update("UPDATE layout_placement SET recommendation_id=NULL WHERE store_id=?", store);
        String directPath = base + "/products/" + x + "/related-products";
        mvc.perform(get(directPath)).andExpect(jsonPath("$").isEmpty());
        batch(z, 2, "ACTIVE", null);
        mvc.perform(get(directPath)).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].productId").value(z));
        jdbc.update("UPDATE inventory_batch SET remaining_quantity=0 WHERE product_id=?", z);
        jdbc.update("DELETE FROM layout_placement WHERE store_id=?", store);
        jdbc.update("UPDATE shopping_cart_item SET product_id=? WHERE store_id=?",otherCoffee,store);
        jdbc.update("UPDATE recommendation SET review_status='REJECTED' WHERE recommendation_id=?", rec);
        for (String fallback : List.of(detail, cartPath, base + "/products/" + x + "/related-products")) {
            mvc.perform(get(fallback).header("Authorization", bearer))
                    .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        }
        jdbc.update("UPDATE recommendation SET review_status='APPROVED' WHERE recommendation_id=?", rec);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM storefront_event WHERE store_id=?", Integer.class, store));
        for (String industry : List.of("ELECTRONICS","OTHER")) {
            jdbc.update("UPDATE store SET industry=? WHERE store_id=?",industry,store);
            for (String route : List.of(detail, cartPath)) {
                mvc.perform(get(route).header("Authorization", bearer)).andExpect(status().isOk())
                        .andExpect(jsonPath("$").isEmpty());
            }
            mvc.perform(post(path).contentType("application/json").content(related))
                    .andExpect(jsonPath("$.forYou.length()").value(1))
                    .andExpect(jsonPath("$.forYou[0].level").value(3));
        }
        jdbc.update("UPDATE store SET industry='FOOD_BEVERAGE' WHERE store_id=?",store);
        jdbc.update("UPDATE product SET status='INACTIVE' WHERE product_id=?",x);
        mvc.perform(post(path).contentType("application/json").content(related))
                .andExpect(jsonPath("$.forYou").isEmpty());
        mvc.perform(post(path).contentType("application/json").content(body))
                .andExpect(jsonPath("$.forYou").isEmpty());
        jdbc.update("UPDATE product SET status='ACTIVE' WHERE product_id=?",x);
        jdbc.update("UPDATE recommendation_analysis SET metrics=? WHERE recommendation_id=?",
                json.writeValueAsString(java.util.Map.of("supportCount",4)),rec);
        mvc.perform(post(path).contentType("application/json").content(related))
                .andExpect(jsonPath("$.forYou.length()").value(1))
                .andExpect(jsonPath("$.forYou[0].level").value(3));
        mvc.perform(post(path).contentType("application/json").content(body))
                .andExpect(jsonPath("$.forYou[0].reason").value("Picked by the store to go with Coffee"));
        for (String fallback : List.of(detail, cartPath))
            mvc.perform(get(fallback).header("Authorization",bearer)).andExpect(jsonPath("$").isEmpty());
        jdbc.update("UPDATE campaign SET published_at=? WHERE store_id=?",java.sql.Timestamp.from(Instant.now().minusSeconds(60)),store);
        mvc.perform(post(path).contentType("application/json").content(body)).andExpect(jsonPath("$.forYou").isEmpty());
        mvc.perform(get(base+"/products/"+x+"/related-products")).andExpect(jsonPath("$").isEmpty());
        jdbc.update("UPDATE campaign SET published_at=CURRENT_TIMESTAMP,source_mining_run_id=NULL WHERE store_id=?",store);
        mvc.perform(post(path).contentType("application/json").content(body)).andExpect(jsonPath("$.forYou").isEmpty());
        mvc.perform(post(path).contentType("application/json").content(related))
                .andExpect(jsonPath("$.forYou.length()").value(1))
                .andExpect(jsonPath("$.forYou[0].level").value(3));
    }

    @Test void historyAndCartComeOnlyFromTheCurrentCustomer() throws Exception {
        int s=store("History",true), actor=user("MERCHANDISER",s);
        int customer=user("END_CUSTOMER",null), other=user("END_CUSTOMER",null);
        int p=product(s,"Tea",false,"ACTIVE",null,null);
        batch(p,5,"ACTIVE",null);
        activeLayout(s,snapshot(s,actor),actor);
        jdbc.update("UPDATE store SET industry='ELECTRONICS' WHERE store_id=?",s);
        jdbc.update("INSERT INTO shopping_cart(store_id,customer_user_id) VALUES (?,?)",s,customer);
        long cart=jdbc.queryForObject("SELECT cart_id FROM shopping_cart WHERE store_id=?",Long.class,s);
        for(String state: List.of("PAID","PAID","PARTIALLY_REFUNDED","REFUNDED","CANCELLED","OLD")) {
            var now=Instant.now();
            var expiry=java.sql.Timestamp.from(now.plusSeconds(900));
            jdbc.update("INSERT INTO checkout_quote(store_id,customer_user_id,cart_id,cart_version,subtotal,savings,total_amount,expires_at) VALUES (?,?,?,1,10,0,10,?)",s,customer,cart,expiry);
            long quote=jdbc.queryForObject("SELECT MAX(quote_id) FROM checkout_quote WHERE store_id=?",Long.class,s);
            jdbc.update("""
                    INSERT INTO customer_order(store_id,customer_user_id,quote_id,idempotency_key,fulfillment_status,
                    payment_status,subtotal,savings,total_amount,paid_amount,expires_at,completed_at)
                    VALUES (?,?,?,?,?,?,10,0,10,10,?,?)
                    """,s,customer,quote,UUID.randomUUID().toString(),state.equals("CANCELLED")?"CANCELLED":"COMPLETED",
                    state.contains("REFUND")?state:"PAID",expiry,java.sql.Timestamp.from(now.minusSeconds(state.equals("OLD")?91*86400:1)));
            jdbc.update("""
                    INSERT INTO customer_order_item(store_id,order_id,product_id,product_name,quantity,unit_price,actual_unit_price,unit_cost,line_total)
                    SELECT store_id,order_id,?,'Tea',2,5,5,2,10 FROM customer_order WHERE quote_id=?
                    """,p,quote);
        }
        String path="/api/storefront/"+slug(s)+"/suggestions";
        String body="{\"viewedProductIds\":[]}";
        String bearer="Bearer "+auth.token(users.findById(customer)).accessToken();
        mvc.perform(post(path).header("Authorization",bearer).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.buyAgain[0].reason").value("Bought 2 times"))
                .andExpect(jsonPath("$.buyAgain[0].reasonType").value("BOUGHT_BEFORE"))
                .andExpect(jsonPath("$.buyAgain[0].reasonCount").value(2))
                .andExpect(jsonPath("$.buyAgain[0].reasonName").doesNotHaveJsonPath());
        mvc.perform(post(path).header("Authorization","Bearer "+auth.token(users.findById(other)).accessToken())
                .contentType("application/json").content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.buyAgain").isEmpty());
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        jdbc.update("UPDATE customer_order SET completed_at=? WHERE store_id=?",
                java.sql.Timestamp.from(now.minus(90, java.time.temporal.ChronoUnit.DAYS)),s);
        assertEquals(3, suggestions.purchases(s,customer,now).get(0).times());
        assertTrue(suggestions.purchases(s,customer,now.plusSeconds(1)).isEmpty());
        jdbc.update("UPDATE customer_order SET completed_at=? WHERE store_id=?",
                java.sql.Timestamp.from(now.minusSeconds(1)),s);
        jdbc.update("INSERT INTO shopping_cart_item(store_id,cart_id,product_id,quantity) VALUES (?,?,?,1)",s,cart,p);
        mvc.perform(post(path).header("Authorization",bearer).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.buyAgain").isEmpty());
    }

    @Test void suggestionRateLimitIsSeparateAndScopedByRemoteAddress() throws Exception {
        String path = "/api/storefront/" + slug(store("Limit",true)) + "/suggestions";
        for (int i=0; i<=120; i++) {
            mvc.perform(post(path).with(req -> { req.setRemoteAddr("192.0.2.17"); return req; })
                    .contentType("application/json").content("{\"viewedProductIds\":[]}"))
                    .andExpect(status().is(i == 120 ? 429 : 200));
        }
        mvc.perform(post(path).contentType("application/json").content("{\"viewedProductIds\":[]}"))
                .andExpect(status().isOk());
    }

    @Test void automaticEvenForExistingCampaignsAndNoSettingsEndpoint() throws Exception {
        int s=store("Settings",true), actor=user("MERCHANDISER",s);
        activeLayout(s,snapshot(s,actor),actor);
        long c=jdbc.queryForObject("SELECT campaign_id FROM campaign WHERE store_id=?",Long.class,s);
        String url="/api/campaigns/"+c, home="/api/storefront/"+slug(s)+"/home";
        String bearer="Bearer "+auth.token(users.findById(actor)).accessToken();
        mvc.perform(get(home)).andExpect(status().isOk()).andExpect(jsonPath("$.personalisation").value(true));
        mvc.perform(get(url).header("Authorization",bearer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.personalisation").doesNotExist()).andExpect(jsonPath("$.buyAgain").doesNotExist());
        mvc.perform(put(url+"/personalisation").header("Authorization",bearer).contentType("application/json")
                .content("{\"expectedVersion\":1,\"personalisation\":true}")).andExpect(status().isNotFound());
        String analytics="/api/dashboard/campaigns/"+c+"/analytics";
        String admin="Bearer "+auth.token(users.findById(user("STORE_ADMIN",s))).accessToken();
        mvc.perform(get(analytics).header("Authorization",admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestionBreakdown[0].clicks").value(0));
        jdbc.update("UPDATE campaign SET status='ENDED' WHERE store_id=?",s);
        mvc.perform(get(analytics).header("Authorization",admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestionBreakdown").doesNotExist());
        jdbc.update("UPDATE campaign SET personalisation_enabled=TRUE WHERE store_id=?",s);
        mvc.perform(get(analytics).header("Authorization",admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestionBreakdown[1].clicks").value(0));
    }

    @Test void suggestionSchemaDoesNotReuseTheMiningScheduleRequest() throws Exception {
        JsonNode api=json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertEquals("#/components/schemas/SuggestionRequest",api.path("paths")
                .path("/api/storefront/{storeSlug}/suggestions").at("/post/requestBody/content/application~1json/schema/$ref").asText());
        assertEquals(10,api.at("/components/schemas/SuggestionRequest/properties/viewedProductIds/maxItems").asInt());
        assertTrue(api.at("/components/schemas/Request/properties").has("frequency"));
    }

    @Test void onlyFirstFourVisibleRelatedCombosExcludeShelfMembers() throws Exception {
        int store = store("Grocery", true), actor = user("MERCHANDISER", store), snap = snapshot(store, actor);
        int start = product(store, "Coffee", false, "ACTIVE", null, null);
        batch(start, 20, "ACTIVE", null);
        var ids = new java.util.ArrayList<Integer>();
        for (int n = 1; n <= 5; n++) {
            int id = product(store, "Extra " + n, false, "ACTIVE", null, null);
            batch(id, 20, "ACTIVE", null);
            ids.add(id);
        }
        jdbc.update("INSERT INTO category(store_id,name,status) VALUES (?, 'Coffee','ACTIVE')", store);
        jdbc.update("UPDATE product SET category_id=(SELECT category_id FROM category WHERE store_id=?) WHERE store_id=?", store, store);
        long layout = activeLayout(store, snap, actor, start, ids.get(0));
        var blocks = new java.util.ArrayList<java.util.Map<String,Object>>();
        for (int i = 0; i < ids.size(); i++) {
            for (int id : List.of(start, ids.get(i))) {
                jdbc.update("""
                        INSERT INTO layout_placement(store_id,layout_id,utility_snapshot_id,product_id,zone,block_no,position)
                        VALUES (?,?,?,?,'BUNDLE',?,?)
                        """, store, layout, snap, id, i + 1, blocks.size() + 1);
                blocks.add(java.util.Map.of("zone", "BUNDLE", "blockNo", i + 1, "productId", id));
            }
        }
        jdbc.update("UPDATE storefront_layout_revision SET placements_json=? WHERE layout_id=?", json.writeValueAsString(blocks), layout);
        long run = miningRun(store, snap, "COMPLETED");
        long rec = recommendation(store, snap, actor, "BUNDLE", List.of(start, ids.get(3), ids.get(4)), true);
        jdbc.update("INSERT INTO high_utility_pattern(store_id,run_id,canonical_key,canonical_hash,utility,utility_spmf,pattern_size) VALUES (?,?,'abc',?,10,10,3)",
                store, run, "a".repeat(64));
        jdbc.update("INSERT INTO recommendation_source(store_id,recommendation_id,run_id,pattern_id,provenance) SELECT store_id,?,run_id,pattern_id,'{}' FROM high_utility_pattern WHERE run_id=?", rec, run);
        jdbc.update("UPDATE campaign SET source_mining_run_id=?,published_at=CURRENT_TIMESTAMP WHERE store_id=?", run, store);
        String base = "/api/storefront/" + slug(store) + "/products/" + start;
        mvc.perform(get(base + "/category-shelf")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].products.length()").value(1))
                .andExpect(jsonPath("$[0].products[0].productId").value(ids.get(4)));
        mvc.perform(get(base + "/related-products")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].productId").value(ids.get(4)));
    }
}
