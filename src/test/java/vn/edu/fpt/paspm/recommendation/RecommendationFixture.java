package vn.edu.fpt.paspm.recommendation;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.*;
import vn.edu.fpt.paspm.auth.AuthService;
import vn.edu.fpt.paspm.user.UserRepository;

/** One Store with chosen baskets, mined by the real engine. Product indexes in {@link #baskets()} refer to {@link #products}. */
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:f06ext;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","spring.datasource.username=sa","spring.datasource.password=","spring.flyway.enabled=true","paspm.jwt-secret=01234567890123456789012345678901","paspm.otp-secret=01234567890123456789012345678901","paspm.bootstrap-email=","paspm.bootstrap-password=","paspm.mining.spmf-jar=${paspm.test.spmf-jar:${user.dir}/../spmf_run/spmf.jar}","paspm.mining.java-executable=${paspm.test.spmf-java:${java.home}/bin/java}","paspm.avatar.directory=/tmp/paspm-test-avatars","spring.jackson.deserialization.fail-on-unknown-properties=true"})
@AutoConfigureMockMvc
abstract class RecommendationFixture {
    @Autowired MockMvc mvc; @Autowired JdbcTemplate jdbc; @Autowired ObjectMapper json;
    @Autowired UserRepository users; @Autowired AuthService auth;
    int store,snapshot; List<Integer> products; String merchant,admin,foreign,customer,system;
    final LocalDate day=LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));

    int[][] baskets() { return new int[][]{{0,1},{0,1},{0},{1},{1},{2},{2}}; }

    @BeforeEach void setup() throws Exception {
        store=newStore("Extension");int other=newStore("Foreign");
        merchant=token("MERCHANDISER",store);admin=token("STORE_ADMIN",store);foreign=token("MERCHANDISER",other);
        customer=token("END_CUSTOMER",null);system=token("SYSTEM_ADMIN",null);
        products=new ArrayList<>();
        int count=Arrays.stream(baskets()).flatMapToInt(Arrays::stream).max().orElseThrow()+1;
        for(int i=0;i<count;i++) {
            jdbc.update("INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status) VALUES (?,?,'Extension test','each',FALSE,10,0,'ACTIVE')",store,"X"+i);
            int product=jdbc.queryForObject("SELECT MAX(product_id) FROM product",Integer.class);products.add(product);
            jdbc.update("INSERT INTO inventory_batch(product_id,batch_code,received_at,initial_quantity,remaining_quantity,status) VALUES (?,'available',CURRENT_TIMESTAMP,10,10,'ACTIVE')",product);
        }
        for(int[] ids:baskets()) {
            String key=UUID.randomUUID().toString();
            jdbc.update("INSERT INTO sales_transaction(store_id,source_system,source_order_id,occurred_at,status,f03_eligible,total_amount,content_sha256) VALUES (?,'F06_TEST',?,?,'COMPLETED',TRUE,20,?)",store,key,day.atStartOfDay(),"a".repeat(64));
            int tx=jdbc.queryForObject("SELECT transaction_id FROM sales_transaction WHERE store_id=? AND source_order_id=?",Integer.class,store,key);
            for(int i:ids)jdbc.update("INSERT INTO transaction_item(store_id,transaction_id,product_id,quantity,unit_price,unit_cost) VALUES (?,?,?,1,10,0)",store,tx,products.get(i));
        }
        snapshot=body(postJson("/api/utility/snapshots",merchant,"{\"rangeStart\":\""+day+"\",\"rangeEnd\":\""+day+"\",\"asOfDate\":\""+day+"\"}").andExpect(status().isCreated())).path("snapshotId").asInt();
    }

    long mine(int snapshotId) throws Exception {
        long version=body(getJson("/api/system/mining/config",system)).path("version").asLong();
        mvc.perform(put("/api/system/mining/config").header("Authorization","Bearer "+system).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("minUtilMode","ABSOLUTE","minUtilValue",1,"expectedVersion",version)))).andExpect(status().isOk());
        long request=body(postJson("/api/system/mining/requests",system,json.writeValueAsString(Map.of("requestKey",UUID.randomUUID(),"storeId",store,"snapshotId",snapshotId)))
            .andExpect(status().isAccepted())).path("requestId").asLong();
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);JsonNode result;
        do {result=body(getJson("/api/mining/requests/"+request,merchant));if(!List.of("PENDING","RUNNING").contains(result.path("status").asText()))break;Thread.sleep(25);}while(System.nanoTime()<end);
        assertEquals("COMPLETED",result.path("status").asText());
        return body(getJson("/api/mining/requests/"+request+"/runs",merchant)).get(0).path("runId").asLong();
    }
    ResultActions generate(long run,String who) throws Exception {return generate(run,who,"BUNDLE","CROSS_SELL","FBT","BANNER");}
    ResultActions generate(long run,String who,String... types) throws Exception {
        return postJson("/api/recommendations/generate",who,json.writeValueAsString(Map.of("miningRunId",run,"types",List.of(types))));
    }
    /** Store Admin update that keeps every current value except the given JSON fields. */
    JsonNode updatePolicy(String... fields) throws Exception {
        var current=body(getJson("/api/recommendations/config",admin));
        var request=json.createObjectNode();request.put("expectedVersion",current.path("version").asLong());
        for(String field:List.of("maxBundleSize","minSupportCount","minSupportRatio","minConfidence","minimumSellableQuantity"))request.set(field,current.path(field));
        for(String field:fields)request.setAll((com.fasterxml.jackson.databind.node.ObjectNode)json.readTree("{"+field+"}"));
        return body(mvc.perform(put("/api/recommendations/config").header("Authorization","Bearer "+admin).contentType(MediaType.APPLICATION_JSON).content(request.toString())).andExpect(status().isOk()));
    }
    JsonNode summary(long run) throws Exception {return body(getJson("/api/recommendations/summary?miningRunId="+run,merchant).andExpect(status().isOk()));}
    static JsonNode type(JsonNode summary,String type) {for(JsonNode t:summary.path("types"))if(type.equals(t.path("type").asText()))return t;throw new AssertionError("No "+type+" in "+summary);}
    /** The one recommendation of this run with the given type, product indexes and anchor index (null when it has none). */
    JsonNode find(long run,String type,Integer anchor,int... indexes) throws Exception {
        var ids=Arrays.stream(indexes).mapToObj(products::get).sorted().toList();
        for(JsonNode item:body(getJson("/api/recommendations?pageSize=100&miningRunId="+run+"&type="+type,merchant).andExpect(status().isOk())).path("items")) {
            var found=new ArrayList<Integer>();item.path("productIds").forEach(id->found.add(id.asInt()));
            if(found.equals(ids)&&(anchor==null?item.path("anchorProductId").isNull():item.path("anchorProductId").asInt()==products.get(anchor)))return item;
        }
        throw new AssertionError("No "+type+" "+ids);
    }
    void review(long id,String action) throws Exception {postJson("/api/recommendations/"+id+"/"+action,merchant,"{\"expectedVersion\":1}").andExpect(status().isOk());}
    int newStore(String name) {jdbc.update("INSERT INTO store(name) VALUES (?)",name+" "+UUID.randomUUID());return jdbc.queryForObject("SELECT MAX(store_id) FROM store",Integer.class);}
    String token(String role,Integer scope) {var u=users.createPendingUser("Extension QA",UUID.randomUUID()+"@example.test",role,scope,null,null);jdbc.update("UPDATE app_user SET status='ACTIVE',email_verified_at=CURRENT_TIMESTAMP WHERE user_id=?",u.id());return auth.token(users.findById(u.id())).accessToken();}
    ResultActions postJson(String path,String who,String payload) throws Exception {return mvc.perform(post(path).header("Authorization","Bearer "+who).contentType(MediaType.APPLICATION_JSON).content(payload));}
    ResultActions getJson(String path,String who) throws Exception {return mvc.perform(get(path).header("Authorization","Bearer "+who));}
    JsonNode body(ResultActions action) throws Exception {return json.readTree(action.andReturn().getResponse().getContentAsString());}
}
