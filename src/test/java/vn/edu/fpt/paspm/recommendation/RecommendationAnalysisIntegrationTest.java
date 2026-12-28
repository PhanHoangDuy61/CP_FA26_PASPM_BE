package vn.edu.fpt.paspm.recommendation;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Amendments 2 and A: metrics of new, reused and older recommendations, and the default review list. */
class RecommendationAnalysisIntegrationTest extends RecommendationFixture {
    @Test void aNewRecommendationCarriesMetricsLabelAndSentences() throws Exception {
        long run=mine(snapshot);generate(run,merchant).andExpect(status().isOk());
        JsonNode analysis=find(run,"CROSS_SELL",0,0,1).path("analysis");
        assertEquals("BEHAVIOR",analysis.path("label").asText());
        // 2 of 7 baskets, sup(0)=3, sup(1)=4: 2*7/(3*4)
        assertEquals(0,new BigDecimal("1.166667").compareTo(analysis.path("metrics").path("lift").decimalValue()));
        assertEquals(0,new BigDecimal("0.4").compareTo(analysis.path("metrics").path("bond").decimalValue()));
        assertEquals(2,analysis.path("summary").size());
        assertEquals("VALUE_ONLY",find(run,"BANNER",null,2).path("analysis").path("label").asText());
    }

    @Test void anOlderRecommendationGetsMetricsFromItsFrozenSourceWithoutChangingItsRecord() throws Exception {
        long run=mine(snapshot);generate(run,merchant).andExpect(status().isOk());
        long id=find(run,"FBT",null,0,1).path("recommendationId").asLong();
        JsonNode expected=body(getJson("/api/recommendations/"+id,merchant)).path("analysis");
        jdbc.update("DELETE FROM recommendation_analysis WHERE store_id=?",store);
        jdbc.update("UPDATE recommendation SET rule_version='F06_RULES_V1_1',policy_snapshot=? WHERE store_id=?","{\"version\":1,\"maxBundleSize\":4,\"minSupportCount\":2,\"minSupportRatio\":0.05,\"minConfidence\":0.50,\"minimumSellableQuantity\":1,\"ruleVersion\":\"F06_RULES_V1_1\"}",store);
        // Live data moves on; the metrics must not.
        jdbc.update("DELETE FROM transaction_item WHERE store_id=?",store);
        String before=record(id);
        JsonNode view=body(getJson("/api/recommendations/"+id,merchant).andExpect(status().isOk()));
        assertEquals(expected,view.path("analysis"));assertTrue(view.path("ruleCheck").path("createdUnderOlderRules").asBoolean());
        assertEquals(before,record(id));
        assertFalse(find(run,"BUNDLE",null,0,1).path("analysis").isNull(),"the whole run is completed at once");
        assertFalse(body(getJson("/api/recommendations?pageSize=1",merchant)).path("items").get(0).path("analysis").isNull());
    }

    @Test void metricsAreNotAvailableWhenTheFrozenSourceFailsItsCheck() throws Exception {
        long run=mine(snapshot);generate(run,merchant).andExpect(status().isOk());
        long id=find(run,"FBT",null,0,1).path("recommendationId").asLong();
        jdbc.update("DELETE FROM recommendation_analysis WHERE store_id=?",store);
        jdbc.update("UPDATE mining_request SET input_snapshot_hash=? WHERE store_id=?","0".repeat(64),store);
        JsonNode view=body(getJson("/api/recommendations/"+id,merchant).andExpect(status().isOk()));
        assertTrue(view.path("analysis").isNull());
        getJson("/api/recommendations?miningRunId="+run,merchant).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].analysis").isEmpty());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM recommendation_analysis WHERE store_id=?",Integer.class,store),"a failed check is not stored as a result");
    }

    @Test void pendingGroupsBelowThePresentRulesLeaveOnlyTheDefaultList() throws Exception {
        long run=mine(snapshot);generate(run,merchant).andExpect(status().isOk());
        long bundle=find(run,"BUNDLE",null,0,1).path("recommendationId").asLong();review(bundle,"approve");
        long fbt=find(run,"FBT",null,0,1).path("recommendationId").asLong();
        updatePolicy("\"minSupportCount\":3");
        String base="/api/recommendations?pageSize=100&miningRunId="+run;
        JsonNode all=body(getJson(base,merchant));JsonNode shown=body(getJson(base+"&visibility=DEFAULT",merchant));JsonNode hidden=body(getJson(base+"&visibility=HIDDEN",merchant));
        assertEquals(8,all.path("totalElements").asInt());assertEquals(3,all.path("hiddenCount").asInt());
        assertEquals(5,shown.path("totalElements").asInt());assertEquals(3,shown.path("hiddenCount").asInt());
        assertTrue(ids(shown).contains(bundle),"approved recommendations stay visible and usable");
        assertEquals(3,hidden.path("totalElements").asInt());assertTrue(ids(hidden).contains(fbt));
        for(JsonNode item:hidden.path("items")) {
            assertEquals("PENDING_REVIEW",item.path("reviewStatus").asText(),"nothing is rejected automatically");
            assertEquals("SUPPORT_POLICY_NOT_MET",item.path("ruleCheck").path("unmetReason").asText());
            assertTrue(item.path("ruleCheck").path("hiddenByDefault").asBoolean());assertTrue(item.path("ruleCheck").path("createdUnderOlderRules").asBoolean());
        }
        JsonNode approved=body(getJson("/api/recommendations/"+bundle,merchant));
        assertTrue(approved.path("readyForConsumption").asBoolean());assertFalse(approved.path("ruleCheck").path("hiddenByDefault").asBoolean());
        getJson("/api/recommendations?visibility=DEFAULT",merchant).andExpect(status().isBadRequest());
        getJson(base+"&visibility=OTHER",merchant).andExpect(status().isBadRequest());
    }

    @Test void aPendingCopyOfADecidedGroupNamesTheDecision() throws Exception {
        long run=mine(snapshot);generate(run,merchant,"BUNDLE").andExpect(status().isOk());
        long decided=find(run,"BUNDLE",null,0,1).path("recommendationId").asLong();
        jdbc.update("INSERT INTO recommendation(store_id,utility_snapshot_id,identity_hash,canonical_key,type,utility,support_count,rule_version,policy_version,policy_snapshot,evidence,generation_eligibility,explanation,created_by) SELECT store_id,utility_snapshot_id,?,canonical_key,type,utility,support_count,rule_version,2,policy_snapshot,evidence,generation_eligibility,explanation,created_by FROM recommendation WHERE recommendation_id=?","f".repeat(64),decided);
        long copy=jdbc.queryForObject("SELECT MAX(recommendation_id) FROM recommendation WHERE store_id=?",Long.class,store);
        jdbc.update("INSERT INTO recommendation_item(recommendation_id,store_id,product_id) SELECT ?,store_id,product_id FROM recommendation_item WHERE recommendation_id=?",copy,decided);
        jdbc.update("INSERT INTO recommendation_source(recommendation_id,store_id,run_id,pattern_id,provenance) SELECT ?,store_id,run_id,pattern_id,provenance FROM recommendation_source WHERE recommendation_id=?",copy,decided);
        review(decided,"reject");
        JsonNode view=body(getJson("/api/recommendations/"+copy,merchant));
        assertEquals("PENDING_REVIEW",view.path("reviewStatus").asText());
        assertEquals("REJECTED",view.path("ruleCheck").path("decidedBy").path("reviewStatus").asText());
        assertEquals(decided,view.path("ruleCheck").path("decidedBy").path("recommendationId").asLong());
        assertTrue(view.path("ruleCheck").path("hiddenByDefault").asBoolean());
        assertTrue(body(getJson("/api/recommendations/"+decided,merchant)).path("ruleCheck").path("decidedBy").isNull());
    }

    String record(long id) throws Exception {return json.writeValueAsString(jdbc.queryForList("SELECT * FROM recommendation WHERE recommendation_id=?",id));}
    static List<Long> ids(JsonNode page){var ids=new ArrayList<Long>();page.path("items").forEach(item->ids.add(item.path("recommendationId").asLong()));return ids;}
}
