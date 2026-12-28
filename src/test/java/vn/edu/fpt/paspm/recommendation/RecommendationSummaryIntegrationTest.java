package vn.edu.fpt.paspm.recommendation;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Items 11 and 13: what one mining run produced and skipped, readable after a reload. Real mining, persistence and HTTP security. */
class RecommendationSummaryIntegrationTest extends RecommendationFixture {
    @Test void skipReasonsStayAvailableAfterTheGenerationResponseIsGone() throws Exception {
        long run=mine(snapshot);
        JsonNode generated=body(generate(run,merchant).andExpect(status().isOk()));
        JsonNode summary=body(getJson("/api/recommendations/summary?miningRunId="+run,merchant).andExpect(status().isOk()));

        assertEquals(run,summary.path("miningRunId").asLong());
        // Baskets {0,1}x2 {0} {1}x2 {2}x2: groups {0},{1},{2},{0,1}
        assertEquals(4,summary.path("minedGroups").asInt());
        JsonNode bundle=type(summary,"BUNDLE");
        assertEquals(1,bundle.path("created").asInt());
        assertEquals(3,bundle.path("skippedGroups").asInt());
        assertEquals(3,bundle.path("skippedChecks").asInt());
        JsonNode reason=bundle.path("skipReasons").get(0);
        assertEquals("PATTERN_REQUIRES_AT_LEAST_TWO_PRODUCTS",reason.path("reason").asText());
        assertEquals(3,reason.path("groups").asInt());
        assertEquals(3,reason.path("checks").asInt());
        // The stored totals are the ones of the response, for every type.
        int checks=0;for(JsonNode t:summary.path("types"))checks+=t.path("skippedChecks").asInt();
        assertEquals(generated.path("skipped").size(),checks);
    }

    @Test void aGroupCheckedOncePerAnchorCountsAsOneGroupAndSeveralChecks() throws Exception {
        updatePolicy("\"minConfidence\":0.9");
        long run=mine(snapshot);generate(run,merchant).andExpect(status().isOk());
        JsonNode crossSell=type(summary(run),"CROSS_SELL");
        JsonNode confidence=null;for(JsonNode r:crossSell.path("skipReasons"))if("CONFIDENCE_POLICY_NOT_MET".equals(r.path("reason").asText()))confidence=r;
        assertNotNull(confidence);
        assertEquals(1,confidence.path("groups").asInt());assertEquals(2,confidence.path("checks").asInt());
        assertEquals(4,crossSell.path("skippedGroups").asInt());assertEquals(5,crossSell.path("skippedChecks").asInt());
    }

    @Test void repeatingTheSameGenerationDoesNotReplaceTheFirstResult() throws Exception {
        long run=mine(snapshot);generate(run,merchant).andExpect(status().isOk());
        JsonNode before=summary(run);
        generate(run,merchant).andExpect(status().isOk()).andExpect(jsonPath("$.createdCount").value(0));
        assertEquals(before,summary(run));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM recommendation_generation WHERE store_id=?",Integer.class,store));
    }

    @Test void runsWithoutAStoredGenerationReportSkipsAsNotAvailable() throws Exception {
        long run=mine(snapshot);
        JsonNode summary=summary(run);
        assertEquals("NOT_GENERATED",summary.path("generationState").asText());
        assertTrue(summary.path("lastGeneration").isNull());
        for(JsonNode t:summary.path("types")) {
            assertTrue(t.path("skipReasons").isNull());assertTrue(t.path("skippedGroups").isNull());
            assertTrue(t.path("skippedChecks").isNull());assertTrue(t.path("created").isNull());assertTrue(t.path("reused").isNull());
        }
    }

    @Test void summaryFollowsStoreIsolationAndRoles() throws Exception {
        long run=mine(snapshot);generate(run,merchant).andExpect(status().isOk());
        getJson("/api/recommendations/summary?miningRunId="+run,admin).andExpect(status().isOk());
        getJson("/api/recommendations/summary?miningRunId="+run,foreign).andExpect(status().isNotFound());
        for(String who:List.of(customer,system))getJson("/api/recommendations/summary?miningRunId="+run,who).andExpect(status().isForbidden());
        getJson("/api/recommendations/summary",merchant).andExpect(status().isBadRequest());
    }
}
