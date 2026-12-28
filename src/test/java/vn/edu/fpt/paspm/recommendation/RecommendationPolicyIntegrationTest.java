package vn.edu.fpt.paspm.recommendation;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** Rules V2: new defaults, saved policies and old JSON (items 1-4 and amendment 3). */
class RecommendationPolicyIntegrationTest extends RecommendationFixture {
    private static final String OLD="{\"version\":3,\"maxBundleSize\":3,\"minSupportCount\":2,\"minSupportRatio\":0.05,\"minConfidence\":0.7,\"minimumSellableQuantity\":2,\"ruleVersion\":\"F06_RULES_V1_1\"}";
    void saveOldPolicy() {
        int actor=jdbc.queryForObject("SELECT MIN(user_id) FROM app_user WHERE store_id=?",Integer.class,store);
        jdbc.update("INSERT INTO recommendation_rule_config(store_id,config_version,config_json,updated_by) VALUES (?,3,?,?)",store,OLD,actor);
    }
    @Test void aStoreWithoutAPolicyGetsTheNewDefaults() throws Exception {
        JsonNode policy=body(getJson("/api/recommendations/config",admin).andExpect(status().isOk()));
        assertEquals(0,new BigDecimal("0.01").compareTo(policy.path("minSupportRatio").decimalValue()));
        assertEquals(2,policy.path("minSupportCount").asInt());assertEquals(20,policy.path("bannerTopN").asInt());
        assertEquals("F06_RULES_V2",policy.path("ruleVersion").asText());
    }
    @Test void aSavedPolicyKeepsItsThresholdsAndUsesTheNewRules() throws Exception {
        saveOldPolicy();
        JsonNode policy=body(getJson("/api/recommendations/config",admin).andExpect(status().isOk()));
        assertEquals(3,policy.path("version").asInt());assertEquals(0,new BigDecimal("0.05").compareTo(policy.path("minSupportRatio").decimalValue()));
        assertEquals(3,policy.path("maxBundleSize").asInt());assertEquals(0,new BigDecimal("0.7").compareTo(policy.path("minConfidence").decimalValue()));
        assertEquals(2,policy.path("minimumSellableQuantity").asInt());
        assertEquals(20,policy.path("bannerTopN").asInt());assertEquals("F06_RULES_V2",policy.path("ruleVersion").asText());
        assertEquals(OLD.replace(" ",""),json.readTree(jdbc.queryForObject("SELECT config_json FROM recommendation_rule_config WHERE store_id=?",String.class,store)).toString().replace("\\","").replaceAll("^\"|\"$",""),"reading never rewrites the saved policy");
    }
    @Test void aRequestWithoutTheBannerLimitKeepsThePresentOne() throws Exception {
        assertEquals(7,updatePolicy("\"bannerTopN\":7").path("bannerTopN").asInt());
        assertEquals(7,updatePolicy("\"minConfidence\":0.6").path("bannerTopN").asInt());
        for(String bad:new String[]{"0","-1","2001","1.5","\"5\""})
            mvc.perform(put("/api/recommendations/config").header("Authorization","Bearer "+admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":3,\"maxBundleSize\":4,\"minSupportCount\":2,\"minSupportRatio\":0.05,\"minConfidence\":0.5,\"minimumSellableQuantity\":1,\"bannerTopN\":"+bad+"}")).andExpect(status().isBadRequest());
    }
    @Test void theBannerLimitIsAppliedToTheWholeRun() throws Exception {
        updatePolicy("\"bannerTopN\":2");long run=mine(snapshot);generate(run,merchant).andExpect(status().isOk());
        JsonNode banner=type(summary(run),"BANNER");
        assertEquals(2,banner.path("created").asInt());assertEquals(2,banner.path("skippedGroups").asInt());
        assertEquals("BANNER_BELOW_TOP_N",banner.path("skipReasons").get(0).path("reason").asText());
    }
    @Test void anOldRecommendationShowsItsOwnPolicyWithoutAGuessedBannerLimit() throws Exception {
        long run=mine(snapshot);generate(run,merchant).andExpect(status().isOk());
        long id=find(run,"BUNDLE",null,0,1).path("recommendationId").asLong();
        jdbc.update("UPDATE recommendation SET policy_snapshot=?,rule_version='F06_RULES_V1_1' WHERE recommendation_id=?",OLD,id);
        JsonNode view=body(getJson("/api/recommendations/"+id,merchant).andExpect(status().isOk()));
        assertEquals("F06_RULES_V1_1",view.path("ruleVersion").asText());assertTrue(view.path("policy").path("bannerTopN").isNull());
    }
}
