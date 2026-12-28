package vn.edu.fpt.paspm.recommendation;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.http.MediaType;

/**
 * Sentences of real recommendations, read from stored metrics and the frozen snapshot.
 * 100 baskets: 10 hold products 0, 1 and 2; 10 only 0; 40 only 1; 40 only 3. Product 0 uses STOCK, 1 EXPIRY, 2 a season only.
 */
class RecommendationExplanationIntegrationTest extends RecommendationFixture {
    int season;
    @Override int[][] baskets() {
        var all=new ArrayList<int[]>();
        for(int i=0;i<10;i++){all.add(new int[]{0,1,2});all.add(new int[]{0});}
        for(int i=0;i<40;i++){all.add(new int[]{1});all.add(new int[]{3});}
        return all.toArray(int[][]::new);
    }
    @BeforeEach void names() {for(int i=0;i<4;i++)jdbc.update("UPDATE product SET name=? WHERE product_id=?","Product "+"ABCD".charAt(i),products.get(i));}

    @Test void aCrossSellNamesTheTwoProductsThatDecideItsLabel() throws Exception {
        long run=mine(snapshot);generate(run,merchant).andExpect(status().isOk());
        JsonNode analysis=find(run,"CROSS_SELL",2,0,1,2).path("analysis");
        assertEquals("VALUE_ONLY",analysis.path("label").asText());
        assertEquals(List.of("Bought together in 10 of 100 baskets (10%): 100% of the 10 baskets with the main product also held the other products, 10 times as often as expected by chance.",
            "But Product A and Product B are not bought together more often than chance.","No priority product: high value only, check carefully."),summary(analysis));
        assertTrue(analysis.path("warning").isNull());
    }

    @Test void everyPriorityProductShowsItsFrozenReasonAndSeasonName() throws Exception {
        long run=prioritised();
        JsonNode view=find(run,"CROSS_SELL",2,0,1,2),analysis=view.path("analysis");
        assertEquals("BUSINESS",analysis.path("label").asText());
        String sentence="3 of 3 products are priority products: Product A (stock priority), Product B (expiry risk), Product C (season Tet 2027).";
        assertEquals(sentence,summary(analysis).get(2));
        JsonNode c=analysis.path("products").get(2);
        assertEquals(products.get(2).intValue(),c.path("productId").asInt());assertEquals("STOCK",c.path("prioritySource").asText());
        assertEquals(0,c.path("priorityValue").asInt());assertEquals(0,new BigDecimal("0.7").compareTo(c.path("seasonWeight").decimalValue()));
        assertEquals("Tet 2027",c.path("seasonName").asText());assertEquals("[\"SEASON\"]",c.path("reasons").toString());
        // Live data moves on; the frozen reason stays.
        send("/api/utility/products/"+products.get(0)+"/stock-priority","{\"stockPriority\":0,\"expectedVersion\":2}");
        jdbc.update("UPDATE season SET name='Renamed',weight=0 WHERE season_id=?",season);
        assertEquals(sentence,summary(read(view.path("recommendationId").asLong()).path("analysis")).get(2));
    }

    @Test void aStoredOlderSentenceIsNeverShownAndTheStoredRowsStayAsTheyAre() throws Exception {
        long run=prioritised();long id=find(run,"CROSS_SELL",2,0,1,2).path("recommendationId").asLong();
        jdbc.update("UPDATE recommendation_analysis SET summary='[\"3 of 3 products have a priority weight above 1.\"]' WHERE recommendation_id=?",id);
        String before=stored(id);
        assertFalse(read(id).path("analysis").toString().contains("priority weight above 1"));
        assertFalse(body(getJson("/api/recommendations?pageSize=100&miningRunId="+run,merchant)).toString().contains("priority weight above 1"));
        assertEquals(before,stored(id));
    }

    @Test void aSnapshotThatDoesNotTellTheReasonSaysNotAvailable() throws Exception {
        long run=prioritised();long id=find(run,"CROSS_SELL",2,0,1,2).path("recommendationId").asLong();
        jdbc.update("UPDATE utility_matrix_item SET expiry_risk=NULL,season_weight=NULL,season_id=NULL,priority_source=NULL,priority_value=NULL WHERE product_id=?",products.get(2));
        assertEquals("3 of 3 products are priority products: Product A (stock priority), Product B (expiry risk), Product C (reason: Not available).",summary(read(id).path("analysis")).get(2));
        jdbc.update("UPDATE utility_snapshot SET config_snapshot='{\"config\":{\"scoringVersion\":\"W9\"}}' WHERE store_id=?",store);
        assertTrue(summary(read(id).path("analysis")).get(2).contains("Product A (reason: Not available)"),"unreadable settings never block the recommendation");
    }

    long prioritised() throws Exception {
        mvc.perform(put("/api/system/utility/lambda-policy").header("Authorization","Bearer "+system).contentType(MediaType.APPLICATION_JSON).content("{\"lambdaMax\":0.5}")).andExpect(status().isOk());
        send("/api/utility/config","{\"alpha\":0.6,\"beta\":0.4,\"lambda\":0.5}");
        jdbc.update("UPDATE product SET requires_expiry=TRUE WHERE product_id=?",products.get(1));
        jdbc.update("UPDATE inventory_batch SET push_day=?,expiry_date=? WHERE product_id=?",day,day.plusDays(9),products.get(1));
        send("/api/utility/products/"+products.get(0)+"/stock-priority","{\"stockPriority\":0.8,\"expectedVersion\":1}");
        season=body(postJson("/api/utility/seasons",merchant,"{\"name\":\"Tet 2027\",\"startDate\":\""+day+"\",\"endDate\":\""+day.plusDays(5)+"\",\"weight\":0.7}").andExpect(status().isCreated())).path("seasonId").asInt();
        mvc.perform(put("/api/utility/seasons/"+season+"/products/"+products.get(2)).header("Authorization","Bearer "+merchant)).andExpect(status().isCreated());
        int taken=body(postJson("/api/utility/snapshots",merchant,"{\"rangeStart\":\""+day+"\",\"rangeEnd\":\""+day+"\",\"asOfDate\":\""+day+"\"}").andExpect(status().isCreated())).path("snapshotId").asInt();
        long run=mine(taken);generate(run,merchant).andExpect(status().isOk());return run;
    }
    void send(String path,String payload) throws Exception {
        mvc.perform(put(path).header("Authorization","Bearer "+merchant).contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(status().isOk());
    }
    JsonNode read(long id) throws Exception {return body(getJson("/api/recommendations/"+id,merchant).andExpect(status().isOk()));}
    String stored(long id) throws Exception {return json.writeValueAsString(jdbc.queryForList("SELECT r.*,a.metrics,a.summary,a.label FROM recommendation r JOIN recommendation_analysis a ON a.recommendation_id=r.recommendation_id WHERE r.recommendation_id=?",id));}
    static List<String> summary(JsonNode analysis){var text=new ArrayList<String>();analysis.path("summary").forEach(s->text.add(s.asText()));return text;}
}
