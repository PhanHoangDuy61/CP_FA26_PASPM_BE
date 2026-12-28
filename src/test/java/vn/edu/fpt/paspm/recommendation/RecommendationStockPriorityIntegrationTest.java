package vn.edu.fpt.paspm.recommendation;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** Phase 1 recommendations with the Phase 2 priority source. Product 0 uses STOCK, product 1 uses EXPIRY. */
class RecommendationStockPriorityIntegrationTest extends RecommendationFixture {
    private static final String OLD="W2_EXPIRY_SEASON_V1",NEW="W2_EXPIRY_STOCK_SEASON_V1";

    @Test void aNewRecommendationRecordsTheSourceAndValueOfEveryProduct() throws Exception {
        long id=bundle();
        JsonNode view=read(id);
        for(String part:new String[]{"generationEligibility","currentEligibility"}) {
            assertEquals(NEW,view.path(part).path("scoringVersion").asText(),part);
            JsonNode stock=product(view.path(part),0),expiry=product(view.path(part),1);
            assertEquals("STOCK",stock.path("prioritySource").asText());
            assertEquals(0,new BigDecimal("0.8").compareTo(stock.path("priorityValue").decimalValue()));
            assertEquals("EXPIRY",expiry.path("prioritySource").asText());
            assertEquals(1,expiry.path("priorityValue").asInt(),"every unit of the batch is past its push day");
            assertEquals(expiry.path("expiryPriorityScore"),expiry.path("priorityValue"));
        }
        assertFalse(view.path("inventoryChanged").asBoolean());
        assertEquals("HYBRID",view.path("analysis").path("label").asText());
        assertEquals(2,view.path("analysis").path("metrics").path("priorityProductIds").size());
    }

    @Test void aStockPriorityWithoutSellableStockCountsAsZero() throws Exception {
        long id=bundle();
        jdbc.update("UPDATE inventory_batch SET remaining_quantity=0 WHERE product_id=?",products.get(0));
        JsonNode view=read(id);
        assertEquals(0,product(view.path("currentEligibility"),0).path("priorityValue").asInt());
        assertEquals("STOCK",product(view.path("currentEligibility"),0).path("prioritySource").asText());
        assertEquals(0,new BigDecimal("0.8").compareTo(product(view.path("generationEligibility"),0).path("priorityValue").decimalValue()));
        assertTrue(view.path("inventoryChanged").asBoolean());
        jdbc.update("UPDATE inventory_batch SET remaining_quantity=10 WHERE product_id=?",products.get(0));
        jdbc.update("UPDATE product SET status='INACTIVE' WHERE product_id=?",products.get(0));
        assertEquals(0,product(read(id).path("currentEligibility"),0).path("priorityValue").asInt());
    }

    @Test void anOldRecommendationKeepsItsStoredShapeAndReportsNoInventoryChange() throws Exception {
        long id=bundle();storeAsOld(id);
        JsonNode view=read(id),old=view.path("generationEligibility");
        assertEquals(OLD,old.path("scoringVersion").asText());
        assertFalse(product(old,0).has("prioritySource"));assertFalse(product(old,0).has("priorityValue"));
        assertTrue(product(old,0).has("expiryPriorityScore"));
        assertEquals(NEW,view.path("currentEligibility").path("scoringVersion").asText());
        assertFalse(view.path("inventoryChanged").asBoolean(),"the new tag is not an inventory change");
        review(id,"approve");
        assertTrue(read(id).path("readyForConsumption").asBoolean());
    }

    @Test void anOldApprovedRecommendationStaysUsable() throws Exception {
        long id=bundle();review(id,"approve");storeAsOld(id);
        JsonNode view=read(id);
        assertEquals("APPROVED",view.path("reviewStatus").asText());
        assertTrue(view.path("readyForConsumption").asBoolean());
        assertFalse(view.path("inventoryChanged").asBoolean());
        assertEquals(OLD,view.path("reviewHistory").get(0).path("eligibilityCheck").path("scoringVersion").asText());
    }

    @Test void anUnknownVersionIsRejected() throws Exception {
        long id=bundle();
        ObjectNode stored=stored(id);stored.put("scoringVersion","W2_SOMETHING_ELSE_V9");
        jdbc.update("UPDATE recommendation SET generation_eligibility=? WHERE recommendation_id=?",stored.toString(),id);
        getJson("/api/recommendations/"+id,merchant).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("UNSUPPORTED_SCORING_VERSION"));
    }

    /** Priorities first, then a new snapshot, mining and generation, as a Merchandiser would do it. */
    long bundle() throws Exception {
        send("/api/system/utility/lambda-policy",system,"{\"lambdaMax\":0.5}");
        send("/api/utility/config",merchant,"{\"alpha\":0.6,\"beta\":0.4,\"lambda\":0.5}");
        jdbc.update("UPDATE product SET requires_expiry=TRUE WHERE product_id=?",products.get(1));
        jdbc.update("UPDATE inventory_batch SET push_day=?,expiry_date=? WHERE product_id=?",day,day.plusDays(9),products.get(1));
        send("/api/utility/products/"+products.get(0)+"/stock-priority",merchant,"{\"stockPriority\":0.8,\"expectedVersion\":1}");
        int taken=body(postJson("/api/utility/snapshots",merchant,"{\"rangeStart\":\""+day+"\",\"rangeEnd\":\""+day+"\",\"asOfDate\":\""+day+"\"}").andExpect(status().isCreated())).path("snapshotId").asInt();
        long run=mine(taken);generate(run,merchant,"BUNDLE").andExpect(status().isOk());
        return find(run,"BUNDLE",null,0,1).path("recommendationId").asLong();
    }
    void send(String path,String who,String payload) throws Exception {
        mvc.perform(put(path).header("Authorization","Bearer "+who).contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(status().isOk());
    }
    JsonNode read(long id) throws Exception {return body(getJson("/api/recommendations/"+id,merchant).andExpect(status().isOk()));}
    JsonNode product(JsonNode eligibility,int index) {
        for(JsonNode p:eligibility.path("products"))if(p.path("productId").asInt()==products.get(index))return p;
        throw new AssertionError("No product "+index+" in "+eligibility);
    }
    ObjectNode stored(long id) throws Exception {return parse(jdbc.queryForObject("SELECT generation_eligibility FROM recommendation WHERE recommendation_id=?",String.class,id));}
    /** H2 keeps a bound string as a JSON string, MySQL as the document itself. */
    ObjectNode parse(String value) throws Exception {JsonNode node=json.readTree(value);return (ObjectNode)(node.isTextual()?json.readTree(node.asText()):node);}
    /** Rewrites a test row the way the code before the join stored it: old tag, no priority fields, same fingerprint. */
    void storeAsOld(long id) throws Exception {
        jdbc.update("UPDATE recommendation SET generation_eligibility=? WHERE recommendation_id=?",old(stored(id)),id);
        for(var row:jdbc.queryForList("SELECT history_id FROM recommendation_review_history WHERE recommendation_id=?",Long.class,id))
            jdbc.update("UPDATE recommendation_review_history SET eligibility_check=? WHERE history_id=?",
                old(parse(jdbc.queryForObject("SELECT eligibility_check FROM recommendation_review_history WHERE history_id=?",String.class,row))),row);
    }
    private static String old(ObjectNode eligibility) {
        eligibility.put("scoringVersion",OLD);
        eligibility.path("products").forEach(p->((ObjectNode)p).remove(java.util.List.of("prioritySource","priorityValue")));
        return eligibility.toString();
    }
}
