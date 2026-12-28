package vn.edu.fpt.paspm.recommendation;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import vn.edu.fpt.paspm.mining.MiningInputBuilder;

/** Items 6 and 7 with amendment B: one group stays one group when the policy, the rules or the run change. */
class RecommendationGroupIdentityIntegrationTest extends RecommendationFixture {
    @Test void aRejectedGroupDoesNotComeBackAfterAPolicyChange() throws Exception {
        long run=mine(snapshot);generate(run,merchant).andExpect(status().isOk());
        long bundle=find(run,"BUNDLE",null,0,1).path("recommendationId").asLong();review(bundle,"reject");
        int before=count();
        updatePolicy("\"minConfidence\":0.4");
        JsonNode again=body(generate(run,merchant).andExpect(status().isOk()));
        assertEquals(0,again.path("createdCount").asInt(),"no group is copied: "+again);
        assertEquals(before,count());
        assertEquals("REJECTED",body(getJson("/api/recommendations/"+bundle,merchant)).path("reviewStatus").asText());
    }

    @Test void approvedAndPendingGroupsAreNotDuplicatedAndNewGroupsAreAdded() throws Exception {
        updatePolicy("\"minConfidence\":0.6");
        long run=mine(snapshot);generate(run,merchant).andExpect(status().isOk());
        assertThrows(AssertionError.class,()->find(run,"CROSS_SELL",1,0,1),"0.5 is below 0.6");
        review(find(run,"BUNDLE",null,0,1).path("recommendationId").asLong(),"approve");
        int before=count();
        updatePolicy("\"minConfidence\":0.5");
        JsonNode again=body(generate(run,merchant).andExpect(status().isOk()));
        assertEquals(1,again.path("createdCount").asInt(),"only the group that now passes is new");
        assertEquals(before,again.path("reusedCount").asInt());
        assertEquals(before+1,count());
        assertEquals("APPROVED",find(run,"BUNDLE",null,0,1).path("reviewStatus").asText());
    }

    @Test void identicalDataInAnotherRunReusesTheDecision() throws Exception {
        long first=mine(snapshot);generate(first,merchant).andExpect(status().isOk());
        review(find(first,"FBT",null,0,1).path("recommendationId").asLong(),"reject");
        int before=count();
        long second=mine(snapshot);
        assertEquals(0,body(generate(second,merchant).andExpect(status().isOk())).path("createdCount").asInt());
        assertEquals(before,count());
        assertEquals("REJECTED",find(second,"FBT",null,0,1).path("reviewStatus").asText());
    }

    @Test void aRecordMadeWithTheOldIdentityIsRecognised() throws Exception {
        long run=mine(snapshot);generate(run,merchant,"BUNDLE").andExpect(status().isOk());
        long id=find(run,"BUNDLE",null,0,1).path("recommendationId").asLong();
        jdbc.update("DELETE FROM recommendation_analysis WHERE recommendation_id=?",id);
        makeOld(id,run,1);
        JsonNode again=body(generate(run,merchant,"BUNDLE").andExpect(status().isOk()));
        assertEquals(0,again.path("createdCount").asInt());assertEquals(1,again.path("reusedCount").asInt());
        assertEquals(id,again.path("recommendationIds").get(0).asLong());
        assertEquals(1,count());
    }

    /** Copies made by the old identity, one per policy version. The copy with the latest review decides; no copy is removed and none is added. */
    @ParameterizedTest @CsvSource({
        "APPROVED,REJECTED,1", "REJECTED,APPROVED,1",
        "APPROVED,PENDING_REVIEW,0", "PENDING_REVIEW,APPROVED,1",
        "REJECTED,PENDING_REVIEW,0", "PENDING_REVIEW,REJECTED,1"})
    void theLatestReviewDecisionOfTheCopiesCounts(String first,String second,int deciding) throws Exception {
        long run=mine(snapshot);generate(run,merchant,"BUNDLE").andExpect(status().isOk());
        long original=find(run,"BUNDLE",null,0,1).path("recommendationId").asLong();
        long[] copies={original,copy(original,run,2)};makeOld(original,run,1);
        jdbc.update("DELETE FROM recommendation_analysis WHERE store_id=?",store);
        decide(copies[0],first,Instant.now().minusSeconds(3600));decide(copies[1],second,Instant.now().minusSeconds(60));

        JsonNode again=body(generate(run,merchant,"BUNDLE").andExpect(status().isOk()));

        assertEquals(0,again.path("createdCount").asInt());assertEquals(1,again.path("reusedCount").asInt());
        assertEquals(copies[deciding],again.path("recommendationIds").get(0).asLong());
        assertEquals(2,count(),"both copies are kept");
        assertEquals(first,statusOf(copies[0]));assertEquals(second,statusOf(copies[1]));
    }

    @Test void anEarlierCopyReviewedLaterDecides() throws Exception {
        long run=mine(snapshot);generate(run,merchant,"BUNDLE").andExpect(status().isOk());
        long original=find(run,"BUNDLE",null,0,1).path("recommendationId").asLong();long later=copy(original,run,2);makeOld(original,run,1);
        decide(original,"REJECTED",Instant.now().minusSeconds(60));decide(later,"APPROVED",Instant.now().minusSeconds(3600));
        assertEquals(original,body(generate(run,merchant,"BUNDLE")).path("recommendationIds").get(0).asLong());
    }

    @Test void theSummaryTellsWhenTheRulesChangedSinceTheLastGeneration() throws Exception {
        long run=mine(snapshot);
        assertEquals("NOT_GENERATED",summary(run).path("generationState").asText());
        generate(run,merchant).andExpect(status().isOk());
        assertEquals("UP_TO_DATE",summary(run).path("generationState").asText());
        updatePolicy("\"minConfidence\":0.4");
        assertEquals("RULES_CHANGED",summary(run).path("generationState").asText());
        generate(run,merchant).andExpect(status().isOk());
        assertEquals("UP_TO_DATE",summary(run).path("generationState").asText());
    }

    @Test void aRunGeneratedBeforePhaseOneCanBeGeneratedAgain() throws Exception {
        long run=mine(snapshot);generate(run,merchant).andExpect(status().isOk());
        jdbc.update("DELETE FROM recommendation_generation_skip WHERE store_id=?",store);
        jdbc.update("DELETE FROM recommendation_generation_type WHERE store_id=?",store);
        jdbc.update("DELETE FROM recommendation_generation WHERE store_id=?",store);
        JsonNode summary=summary(run);
        assertEquals("RULES_CHANGED",summary.path("generationState").asText());
        assertTrue(summary.path("lastGeneration").isNull());
        assertTrue(type(summary,"BUNDLE").path("skipReasons").isNull());
    }

    int count(){return jdbc.queryForObject("SELECT COUNT(*) FROM recommendation WHERE store_id=?",Integer.class,store);}
    String statusOf(long id){return jdbc.queryForObject("SELECT review_status FROM recommendation WHERE recommendation_id=?",String.class,id);}
    /** Rewrites a test row the way the code before DEC-20261228-01 stored it. */
    void makeOld(long id,long run,long policyVersion) {
        jdbc.update("UPDATE recommendation SET rule_version='F06_RULES_V1_1',policy_version=?,identity_hash=? WHERE recommendation_id=?",policyVersion,oldIdentity(id,run,policyVersion),id);
    }
    /** The identity formula of commit bf45791, written out here on purpose. */
    String oldIdentity(long id,long run,long policyVersion) {
        var r=jdbc.queryForMap("SELECT r.*,q.input_snapshot_hash,q.min_util_spmf FROM recommendation r JOIN mining_run m ON m.run_id=? JOIN mining_request q ON q.request_id=m.request_id WHERE r.recommendation_id=?",run,id);
        return MiningInputBuilder.sha(r.get("utility_snapshot_id")+"|"+r.get("input_snapshot_hash")+"|"+r.get("min_util_spmf")+"|"+((java.math.BigDecimal)r.get("utility")).stripTrailingZeros().toPlainString()
            +"|F06_RULES_V1_1|"+policyVersion+"|"+r.get("canonical_key")+"|"+r.get("type")+"|"+r.get("anchor_product_id"));
    }
    long copy(long id,long run,long policyVersion) {
        jdbc.update("INSERT INTO recommendation(store_id,utility_snapshot_id,identity_hash,canonical_key,type,anchor_product_id,utility,support_count,rule_version,policy_version,policy_snapshot,evidence,generation_eligibility,explanation,created_by) SELECT store_id,utility_snapshot_id,?,canonical_key,type,anchor_product_id,utility,support_count,'F06_RULES_V1_1',?,policy_snapshot,evidence,generation_eligibility,explanation,created_by FROM recommendation WHERE recommendation_id=?",oldIdentity(id,run,policyVersion),policyVersion,id);
        long copy=jdbc.queryForObject("SELECT MAX(recommendation_id) FROM recommendation WHERE store_id=?",Long.class,store);
        jdbc.update("INSERT INTO recommendation_item(recommendation_id,store_id,product_id) SELECT ?,store_id,product_id FROM recommendation_item WHERE recommendation_id=?",copy,id);
        jdbc.update("INSERT INTO recommendation_source(recommendation_id,store_id,run_id,pattern_id,provenance) SELECT ?,store_id,run_id,pattern_id,provenance FROM recommendation_source WHERE recommendation_id=?",copy,id);
        return copy;
    }
    void decide(long id,String status,Instant at) {
        if("PENDING_REVIEW".equals(status))return;
        int actor=jdbc.queryForObject("SELECT created_by FROM recommendation WHERE recommendation_id=?",Integer.class,id);
        jdbc.update("UPDATE recommendation SET review_status=?,version=2,reviewed_by=?,reviewed_at=? WHERE recommendation_id=?",status,actor,Timestamp.from(at),id);
    }
}
