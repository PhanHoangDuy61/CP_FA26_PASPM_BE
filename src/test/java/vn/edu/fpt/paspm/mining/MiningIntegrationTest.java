package vn.edu.fpt.paspm.mining;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.fpt.paspm.auth.AuthService;
import vn.edu.fpt.paspm.user.UserRepository;
import vn.edu.fpt.paspm.recommendation.FrozenEvidenceReader;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:mining;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","spring.datasource.username=sa","spring.datasource.password=","spring.flyway.enabled=true","paspm.jwt-secret=01234567890123456789012345678901","paspm.otp-secret=01234567890123456789012345678901","paspm.bootstrap-email=","paspm.bootstrap-password=","paspm.mining.spmf-jar=${paspm.test.spmf-jar:${user.dir}/../spmf_run/spmf.jar}","paspm.mining.java-executable=${paspm.test.spmf-java:${java.home}/bin/java}","paspm.avatar.directory=/tmp/paspm-test-avatars"})
@AutoConfigureMockMvc
class MiningIntegrationTest {
    @Autowired MockMvc mvc; @Autowired JdbcTemplate jdbc; @Autowired ObjectMapper json;
    @Autowired UserRepository users; @Autowired AuthService auth;
    int store,snapshot;List<Integer> products;String merchant,admin,foreign,customer,system;
    @BeforeEach void setup()throws Exception{
        jdbc.update("INSERT INTO store(name) VALUES (?)","Mining "+UUID.randomUUID());store=jdbc.queryForObject("SELECT MAX(store_id) FROM store",Integer.class);
        merchant=token("MERCHANDISER",store);admin=token("STORE_ADMIN",store);customer=token("END_CUSTOMER",null);system=token("SYSTEM_ADMIN",null);
        jdbc.update("INSERT INTO store(name) VALUES (?)","Other "+UUID.randomUUID());foreign=token("MERCHANDISER",jdbc.queryForObject("SELECT MAX(store_id) FROM store",Integer.class));
        products=new ArrayList<>();for(int i=1;i<=7;i++){
            jdbc.update("INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status) VALUES (?,?,'Frozen','each',FALSE,100,0,'ACTIVE')",store,"M"+i);
            products.add(jdbc.queryForObject("SELECT MAX(product_id) FROM product",Integer.class));
        }
        String[] lines=SpmfMiningEngineTest.INPUT.split("\n");
        for(String line:lines){
            var parts=line.split(":");String key=UUID.randomUUID().toString();
            jdbc.update("INSERT INTO sales_transaction(store_id,source_system,source_order_id,occurred_at,status,f03_eligible,total_amount,content_sha256) VALUES (?,'TEST',?,'2026-10-19 00:00:00','COMPLETED',TRUE,100,?)",store,key,"a".repeat(64));
            int tx=jdbc.queryForObject("SELECT transaction_id FROM sales_transaction WHERE store_id=? AND source_order_id=?",Integer.class,store,key);
            String[] ids=parts[0].split(" "),utils=parts[2].split(" ");
            for(int i=0;i<ids.length;i++)jdbc.update("INSERT INTO transaction_item(store_id,transaction_id,product_id,quantity,unit_price,unit_cost) VALUES (?,?,?,1,?,0)",store,tx,products.get(Integer.parseInt(ids[i])-1),Integer.parseInt(utils[i]));
        }
        var created=postJson("/api/utility/snapshots",merchant,"{\"rangeStart\":\"2026-10-19\",\"rangeEnd\":\"2026-10-19\",\"asOfDate\":\"2026-10-19\"}").andExpect(status().isCreated()).andReturn();
        snapshot=json.readTree(created.getResponse().getContentAsString()).path("snapshotId").asInt();
        configure(30);
    }
    @Autowired MiningScheduledSnapshot scheduledSnapshot;
    @Autowired MiningScheduledRequest scheduledRequest;
    @Autowired MiningOccurrenceDispatcher occurrenceDispatcher;
    @Autowired MiningOccurrenceLease occurrenceLeases;
    @Autowired MiningOccurrenceProcessor occurrenceProcessor;
    @Test void pollDiscoversPendingOccurrenceAndEventuallyCompletes() throws Exception {
        int actor=jdbc.queryForObject("SELECT u.user_id FROM app_user u JOIN role r ON r.role_id=u.role_id WHERE r.code='SYSTEM_SCHEDULER'",Integer.class); // D9: occurrences run as the scheduler principal
        long version=jdbc.queryForObject("SELECT config_version FROM mining_config_head WHERE config_id=1",Long.class);
        jdbc.update("INSERT INTO mining_schedule(store_id,created_by,updated_by,frequency,day_of_week,local_time,time_zone,lookback_days,enabled) VALUES (?,?,?,'WEEKLY',1,'09:00','Asia/Ho_Chi_Minh',7,TRUE)",store,actor,actor);
        long schedule=jdbc.queryForObject("SELECT MAX(schedule_id) FROM mining_schedule",Long.class);
        jdbc.update("INSERT INTO mining_schedule_occurrence(schedule_id,store_id,scheduled_at,schedule_version,config_version,request_key,status,actor_id,range_start,range_end,analysis_date,time_zone,compare_algorithms) VALUES (?,?,CURRENT_TIMESTAMP,1,?,?,'PENDING',?,'2026-10-19','2026-10-19','2026-10-20','Asia/Ho_Chi_Minh',TRUE)",schedule,store,version,UUID.randomUUID().toString(),actor);
        long occurrence=jdbc.queryForObject("SELECT MAX(occurrence_id) FROM mining_schedule_occurrence",Long.class);
        occurrenceDispatcher.poll();
        Long request=jdbc.queryForObject("SELECT request_id FROM mining_schedule_occurrence WHERE occurrence_id=?",Long.class,occurrence);assertNotNull(request);
        assertEquals(actor,jdbc.queryForObject("SELECT requested_by FROM mining_request WHERE request_id=?",Integer.class,request));
        int merchantId=jdbc.queryForObject("""
                SELECT u.user_id FROM app_user u JOIN role r ON r.role_id=u.role_id
                WHERE u.store_id=? AND r.code='MERCHANDISER'
                ORDER BY u.user_id DESC LIMIT 1
                """,Integer.class,store);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM mining_request WHERE requested_by=?",Integer.class,merchantId));
        await(request);occurrenceDispatcher.reconcile();
        assertEquals("COMPLETED",jdbc.queryForObject("SELECT status FROM mining_schedule_occurrence WHERE occurrence_id=?",String.class,occurrence));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM mining_request WHERE store_id=?",Integer.class,store));
    }
    @Test void dispatcherCreatesFreshSnapshotAndReconcilesCompletedRequest() throws Exception {
        int actor=jdbc.queryForObject("SELECT u.user_id FROM app_user u JOIN role r ON r.role_id=u.role_id WHERE r.code='SYSTEM_SCHEDULER'",Integer.class); // D9: occurrences run as the scheduler principal
        long version=jdbc.queryForObject("SELECT config_version FROM mining_config_head WHERE config_id=1",Long.class);
        jdbc.update("INSERT INTO mining_schedule(store_id,created_by,updated_by,frequency,day_of_week,local_time,time_zone,lookback_days,enabled) VALUES (?,?,?,'WEEKLY',1,'09:00','Asia/Ho_Chi_Minh',7,TRUE)",store,actor,actor);
        long schedule=jdbc.queryForObject("SELECT MAX(schedule_id) FROM mining_schedule",Long.class);
        jdbc.update("INSERT INTO mining_schedule_occurrence(schedule_id,store_id,scheduled_at,schedule_version,config_version,request_key,status,actor_id,range_start,range_end,analysis_date,time_zone,compare_algorithms) VALUES (?,?,CURRENT_TIMESTAMP,1,?,?,'PENDING',?,'2026-10-19','2026-10-19','2026-10-20','Asia/Ho_Chi_Minh',FALSE)",schedule,store,version,UUID.randomUUID().toString(),actor);
        long occurrence=jdbc.queryForObject("SELECT MAX(occurrence_id) FROM mining_schedule_occurrence",Long.class);
        var old=occurrenceLeases.claim(occurrence,"old-owner").orElseThrow();
        var past=java.sql.Timestamp.from(jdbc.queryForObject("SELECT CURRENT_TIMESTAMP",java.sql.Timestamp.class).toInstant().minusSeconds(1));
        jdbc.update("UPDATE mining_schedule_occurrence SET lease_until=? WHERE occurrence_id=?",past,occurrence);
        var current=occurrenceLeases.claim(occurrence,"new-owner").orElseThrow();
        assertThrows(IllegalStateException.class,()->occurrenceProcessor.process(old));
        assertNull(jdbc.queryForObject("SELECT snapshot_id FROM mining_schedule_occurrence WHERE occurrence_id=?",Integer.class,occurrence));
        configure(100);occurrenceProcessor.process(current);
        var row=jdbc.queryForMap("SELECT * FROM mining_schedule_occurrence WHERE occurrence_id=?",occurrence);
        int fresh=((Number)row.get("snapshot_id")).intValue();long request=((Number)row.get("request_id")).longValue();
        assertNotEquals(snapshot,fresh);assertEquals(version,jdbc.queryForObject("SELECT config_version FROM mining_request WHERE request_id=?",Long.class,request));
        assertEquals(30,miningRepository.find(store,request).view().minUtilSpmf());
        await(request);occurrenceDispatcher.reconcile();
        assertEquals("COMPLETED",jdbc.queryForObject("SELECT status FROM mining_schedule_occurrence WHERE occurrence_id=?",String.class,occurrence));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM mining_request WHERE store_id=?",Integer.class,store));
    }
    // D8 (confirmed 2026-11-02): once the Mining Request has committed it finishes, whatever happens to the schedule or the policy afterwards
    long stageOccurrence() {
        int actor=jdbc.queryForObject("SELECT u.user_id FROM app_user u JOIN role r ON r.role_id=u.role_id WHERE r.code='SYSTEM_SCHEDULER'",Integer.class);
        long version=jdbc.queryForObject("SELECT config_version FROM mining_config_head WHERE config_id=1",Long.class);
        jdbc.update("INSERT INTO mining_schedule(store_id,created_by,updated_by,frequency,day_of_week,local_time,time_zone,lookback_days,enabled) VALUES (?,?,?,'WEEKLY',1,'09:00','Asia/Ho_Chi_Minh',7,TRUE)",store,actor,actor);
        long schedule=jdbc.queryForObject("SELECT MAX(schedule_id) FROM mining_schedule",Long.class);
        jdbc.update("INSERT INTO mining_schedule_occurrence(schedule_id,store_id,scheduled_at,schedule_version,config_version,request_key,status,actor_id,range_start,range_end,analysis_date,time_zone,compare_algorithms) VALUES (?,?,CURRENT_TIMESTAMP,1,?,?,'PENDING',?,'2026-10-19','2026-10-19','2026-10-20','Asia/Ho_Chi_Minh',FALSE)",schedule,store,version,UUID.randomUUID().toString(),actor);
        return jdbc.queryForObject("SELECT MAX(occurrence_id) FROM mining_schedule_occurrence",Long.class);
    }
    @Test void disablingTheScheduleAndChangingThePolicyAfterTheRequestCommittedDoesNotStopOrAlterIt() throws Exception {
        long occurrence=stageOccurrence();
        long version=jdbc.queryForObject("SELECT config_version FROM mining_config_head WHERE config_id=1",Long.class);
        long schedule=jdbc.queryForObject("SELECT schedule_id FROM mining_schedule_occurrence WHERE occurrence_id=?",Long.class,occurrence);
        occurrenceDispatcher.poll();
        var committed=jdbc.queryForMap("SELECT request_id,status FROM mining_schedule_occurrence WHERE occurrence_id=?",occurrence);
        assertEquals("DISPATCHED",committed.get("status"));
        long request=((Number)committed.get("request_id")).longValue();
        jdbc.update("UPDATE mining_schedule SET enabled=FALSE,next_fire_at=NULL,schedule_version=schedule_version+1 WHERE schedule_id=?",schedule);
        configure(77);
        assertTrue(jdbc.queryForObject("SELECT config_version FROM mining_config_head WHERE config_id=1",Long.class)>version);
        await(request);occurrenceDispatcher.reconcile();
        var finished=jdbc.queryForMap("SELECT status,failure_code,failure_message,config_version,schedule_version FROM mining_schedule_occurrence WHERE occurrence_id=?",occurrence);
        assertEquals("COMPLETED",finished.get("status"),"the committed request ran to completion although the schedule was disabled meanwhile");
        assertNull(finished.get("failure_code"));assertNull(finished.get("failure_message"));
        assertEquals(version,((Number)finished.get("config_version")).longValue());
        assertEquals(version,jdbc.queryForObject("SELECT config_version FROM mining_request WHERE request_id=?",Long.class,request),"the request keeps the policy it was created under");
        assertEquals(1L,((Number)finished.get("schedule_version")).longValue());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM mining_request WHERE store_id=?",Integer.class,store));
    }
    @Test void aReplayedOccurrenceThatAlreadyOwnsItsRequestIsLinkedAgainEvenWhileTheScheduleIsDisabled() throws Exception {
        long occurrence=stageOccurrence();
        long schedule=jdbc.queryForObject("SELECT schedule_id FROM mining_schedule_occurrence WHERE occurrence_id=?",Long.class,occurrence);
        occurrenceDispatcher.poll();
        long request=jdbc.queryForObject("SELECT request_id FROM mining_schedule_occurrence WHERE occurrence_id=?",Long.class,occurrence);
        // a crash between the request commit and the last bookkeeping step leaves the lease behind
        jdbc.update("UPDATE mining_schedule_occurrence SET status='PROCESSING',lease_owner='crashed-owner',lease_until=TIMESTAMPADD(SECOND,-5,CURRENT_TIMESTAMP),attempt_count=1 WHERE occurrence_id=?",occurrence);
        jdbc.update("UPDATE mining_schedule SET enabled=FALSE,next_fire_at=NULL,schedule_version=schedule_version+1 WHERE schedule_id=?",schedule);
        occurrenceDispatcher.poll();
        var row=jdbc.queryForMap("SELECT status,request_id FROM mining_schedule_occurrence WHERE occurrence_id=?",occurrence);
        assertEquals("DISPATCHED",row.get("status"));
        assertEquals(request,((Number)row.get("request_id")).longValue(),"no second request is created");
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM mining_request WHERE store_id=?",Integer.class,store));
        await(request);occurrenceDispatcher.reconcile();
        assertEquals("COMPLETED",jdbc.queryForObject("SELECT status FROM mining_schedule_occurrence WHERE occurrence_id=?",String.class,occurrence));
    }
    @Test void occurrenceCreatesFreshSnapshotOnceWithNewTransactions() throws Exception {
        int actor=jdbc.queryForObject("SELECT u.user_id FROM app_user u JOIN role r ON r.role_id=u.role_id WHERE r.code='SYSTEM_SCHEDULER'",Integer.class); // D9: occurrences run as the scheduler principal
        long version=jdbc.queryForObject("SELECT config_version FROM mining_config_head WHERE config_id=1",Long.class);
        jdbc.update("INSERT INTO mining_schedule(store_id,created_by,updated_by,frequency,day_of_week,local_time,time_zone,lookback_days,enabled) VALUES (?,?,?,'WEEKLY',1,'09:00','Asia/Ho_Chi_Minh',7,TRUE)",store,actor,actor);
        long schedule=jdbc.queryForObject("SELECT MAX(schedule_id) FROM mining_schedule",Long.class);
        jdbc.update("INSERT INTO mining_schedule_occurrence(schedule_id,store_id,scheduled_at,schedule_version,config_version,request_key,status,actor_id,range_start,range_end,analysis_date,time_zone,compare_algorithms) VALUES (?,?,CURRENT_TIMESTAMP,1,?,?,'PENDING',?,'2026-10-19','2026-10-19','2026-10-20','Asia/Ho_Chi_Minh',FALSE)",schedule,store,version,UUID.randomUUID().toString(),actor);
        long occurrence=jdbc.queryForObject("SELECT MAX(occurrence_id) FROM mining_schedule_occurrence",Long.class);
        String key=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO sales_transaction(store_id,source_system,source_order_id,occurred_at,status,f03_eligible,total_amount,content_sha256) VALUES (?,'TEST',?,'2026-10-19 00:00:00','COMPLETED',TRUE,10,?)",store,key,"c".repeat(64));
        int tx=jdbc.queryForObject("SELECT transaction_id FROM sales_transaction WHERE store_id=? AND source_order_id=?",Integer.class,store,key);
        jdbc.update("INSERT INTO transaction_item(store_id,transaction_id,product_id,quantity,unit_price,unit_cost) VALUES (?,?,?,1,10,0)",store,tx,products.get(0));
        long oldRows=snapshotRepository.countItems(store,snapshot);
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        int fresh;
        try {
            var gate=new java.util.concurrent.CountDownLatch(1);
            var first=pool.submit(()->{gate.await();return scheduledSnapshot.prepare(occurrence);});
            var second=pool.submit(()->{gate.await();return scheduledSnapshot.prepare(occurrence);});
            gate.countDown(); fresh=first.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(fresh,second.get(10,java.util.concurrent.TimeUnit.SECONDS));
        } finally {pool.shutdownNow();}
        assertNotEquals(snapshot,fresh);
        assertEquals(oldRows+1,snapshotRepository.countItems(store,fresh));
        assertEquals(oldRows,snapshotRepository.countItems(store,snapshot));
        assertEquals(fresh,scheduledSnapshot.prepare(occurrence));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM utility_snapshot WHERE snapshot_id=?",Integer.class,fresh));
        getJson("/api/system/mining/schedules/"+schedule+"/occurrences",system).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].snapshotId").value(fresh)).andExpect(jsonPath("$.items[0].configVersion").value(version));
        getJson("/api/system/mining/schedules/"+schedule+"/occurrences",merchant).andExpect(status().isForbidden());
        getJson("/api/system/mining/schedules/9999999/occurrences",system).andExpect(status().isNotFound());
        configure(100); // the occurrence must use the already pinned version, not the new head
        MiningContracts.RequestView job;
        var requestPool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var gate=new java.util.concurrent.CountDownLatch(1);
            var first=requestPool.submit(()->{gate.await();return scheduledRequest.submit(occurrence);});
            var second=requestPool.submit(()->{gate.await();return scheduledRequest.submit(occurrence);});
            gate.countDown();job=first.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(job.requestId(),second.get(10,java.util.concurrent.TimeUnit.SECONDS).requestId());
        } finally {requestPool.shutdownNow();}
        assertEquals(30,job.minUtilSpmf());
        assertEquals(version,jdbc.queryForObject("SELECT config_version FROM mining_request WHERE request_id=?",Long.class,job.requestId()));
        assertEquals(job.requestId(),scheduledRequest.submit(occurrence).requestId());
        assertEquals(List.of(MiningEngine.Algorithm.EFIM),job.algorithms());
        assertEquals("NOT_REQUESTED",job.comparisonStatus());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM mining_request WHERE store_id=?",Integer.class,store));
        await(job.requestId());
    }
    @Test void systemAdminSubmitsFrozenPolicyForAnExplicitStoreWithoutLegacyBypass() throws Exception {
        var config=json.readTree(getJson("/api/system/mining/config",system).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long version=config.path("version").asLong();
        String policy="{\"minUtilMode\":\"ABSOLUTE\",\"minUtilValue\":30,\"expectedVersion\":"+version+"}";
        mvc.perform(put("/api/system/mining/config").header("Authorization","Bearer "+system).contentType(MediaType.APPLICATION_JSON).content(policy)).andExpect(status().isOk());
        postJson("/api/mining/requests",merchant,legacyPayload()).andExpect(status().isBadRequest());
        String body="{\"storeId\":"+store+",\"snapshotId\":"+snapshot+",\"requestKey\":\""+UUID.randomUUID()+"\"}";
        postJson("/api/system/mining/requests",merchant,body).andExpect(status().isForbidden());
        var created=json.readTree(postJson("/api/system/mining/requests",system,body).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
        assertEquals(store,created.path("storeId").asInt());
        assertEquals("EFIM",created.path("algorithms").get(0).asText());
        assertEquals(version+1,jdbc.queryForObject("SELECT config_version FROM mining_request WHERE request_id=?",Long.class,created.path("requestId").asLong()));
        postJson("/api/system/mining/requests",system,body.replace("\"storeId\":"+store,"\"storeId\":99999999")).andExpect(status().isNotFound());
        getJson("/api/mining/requests/"+created.path("requestId").asLong(),foreign).andExpect(status().isNotFound());
        await(created.path("requestId").asLong());
        long runId=jdbc.queryForObject("SELECT MIN(run_id) FROM mining_run WHERE request_id=?",Long.class,created.path("requestId").asLong());
        getJson("/api/system/mining/stores/"+store+"/runs/"+runId+"/benchmark",system).andExpect(status().isNotFound());
    }

    @Test void dailyMiningQuotaCountsEachCommittedRequestOnceForItsUserAndStoreDate() throws Exception {
        org.mockito.Mockito.doNothing().when(miningEngine).requireAvailable();
        org.mockito.Mockito.doThrow(new SpmfMiningEngine.ExecutionFailure("TIMED_OUT", "Quota timeout fixture"))
            .when(miningEngine).execute(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyInt());

        String firstPayload=payload(UUID.randomUUID().toString());
        long firstId=json.readTree(postJson("/api/system/mining/requests",system,firstPayload)
            .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("requestId").asLong();
        terminal(firstId);
        org.mockito.Mockito.doReturn(new MiningEngine.Output(Map.of(),1,1,"quota-test"))
            .when(miningEngine).execute(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyInt());

        List<Long> ids=new ArrayList<>(List.of(firstId));
        for(int i=1;i<3;i++){
            ids.add(json.readTree(postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString()))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("requestId").asLong());
        }
        postJson("/api/system/mining/requests",system,firstPayload).andExpect(status().isAccepted())
            .andExpect(jsonPath("$.requestId").value(firstId));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM mining_request WHERE requested_by=?",Integer.class,systemUserId()));
        assertEquals("FAILED",jdbc.queryForObject("SELECT status FROM mining_request WHERE request_id=?",String.class,firstId));
        assertEquals("TIMED_OUT",jdbc.queryForObject("SELECT status FROM mining_run WHERE request_id=?",String.class,firstId));

        postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString()))
            .andExpect(status().is(429))
            .andExpect(jsonPath("$.code").value("MINING_DAILY_LIMIT_EXCEEDED"))
            .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("3")));

        long otherUser=json.readTree(postJson("/api/mining/requests",merchant,
                "{\"requestKey\":\""+UUID.randomUUID()+"\",\"snapshotId\":"+snapshot+"}")
            .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("requestId").asLong();
        await(otherUser);

        ZoneId zone=ZoneId.of("Asia/Ho_Chi_Minh");
        LocalDate previousDate=LocalDate.now(zone).minusDays(1);
        Instant previousDay=previousDate.atTime(12,0).atZone(zone).toInstant();
        jdbc.update("UPDATE mining_request SET created_at=? WHERE requested_by=?",
                java.sql.Timestamp.from(previousDay),systemUserId());
        assertEquals(previousDate,previousDay.atZone(zone).toLocalDate());
        Instant todayStart=previousDate.plusDays(1).atStartOfDay(zone).toInstant();
        Instant tomorrowStart=previousDate.plusDays(2).atStartOfDay(zone).toInstant();
        assertEquals(0,jdbc.queryForObject("""
                SELECT COUNT(*) FROM mining_request
                WHERE requested_by=? AND created_at>=? AND created_at<?
                """,Integer.class,systemUserId(),java.sql.Timestamp.from(todayStart),java.sql.Timestamp.from(tomorrowStart)));
        long nextDay=json.readTree(postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString()))
            .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("requestId").asLong();
        await(nextDay);
        assertEquals(1,jdbc.queryForObject("""
                SELECT COUNT(*) FROM mining_request
                WHERE requested_by=? AND created_at>=? AND created_at<?
                """,Integer.class,systemUserId(),
                java.sql.Timestamp.from(todayStart),java.sql.Timestamp.from(tomorrowStart)));
    }

    @Test void concurrentMiningSubmissionsCannotRacePastTheDailyQuota() throws Exception {
        org.mockito.Mockito.doNothing().when(miningEngine).requireAvailable();
        org.mockito.Mockito.doReturn(new MiningEngine.Output(Map.of(),1,1,"quota-concurrency-test"))
            .when(miningEngine).execute(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyInt());
        for(int i=0;i<2;i++){
            long id=json.readTree(postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString()))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("requestId").asLong();
            await(id);
        }

        var executor=java.util.concurrent.Executors.newFixedThreadPool(2);
        var start=new java.util.concurrent.CountDownLatch(1);
        try {
            var first=executor.submit(()->{
                start.await();
                return postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString())).andReturn().getResponse();
            });
            var second=executor.submit(()->{
                start.await();
                return postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString())).andReturn().getResponse();
            });
            start.countDown();
            var responses=List.of(first.get(20,java.util.concurrent.TimeUnit.SECONDS),
                    second.get(20,java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(1,responses.stream().filter(response->response.getStatus()==202).count());
            assertEquals(1,responses.stream().filter(response->response.getStatus()==429).count());
            var rejected=responses.stream().filter(response->response.getStatus()==429).findFirst().orElseThrow();
            assertEquals("MINING_DAILY_LIMIT_EXCEEDED",json.readTree(rejected.getContentAsString()).path("code").asText());
            assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM mining_request WHERE requested_by=?",Integer.class,systemUserId()));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test void configuredLegacyAlgorithmStillCreatesOnlyEfimAndBenchmarkRoutesAreAbsent() throws Exception {
        long version=jdbc.queryForObject("SELECT config_version FROM mining_config_head WHERE config_id=1",Long.class);
        jdbc.update("UPDATE mining_config_version SET algorithm='HUI_MINER' WHERE config_version=?",version);
        org.mockito.Mockito.doNothing().when(miningEngine).requireAvailable();
        org.mockito.Mockito.doReturn(new MiningEngine.Output(Map.of(),1,1,"test")).when(miningEngine)
            .execute(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyInt());
        String body=payload(UUID.randomUUID().toString());
        postJson("/api/system/mining/requests",system,body.replace("}",",\"compareAlgorithms\":true}"))
            .andExpect(status().isBadRequest());
        long id=json.readTree(postJson("/api/system/mining/requests",system,body).andExpect(status().isAccepted())
            .andReturn().getResponse().getContentAsString()).path("requestId").asLong();
        await(id);
        var request=miningRepository.find(store,id).view();
        assertEquals(List.of(MiningEngine.Algorithm.EFIM),request.algorithms());
        assertEquals("NOT_REQUESTED",request.comparisonStatus());
        assertEquals(1,miningRepository.runs(store,id).size());
        assertEquals("EFIM",miningRepository.runs(store,id).get(0).algorithm().name());
        getJson("/api/system/mining/stores/"+store+"/runs/"+miningRepository.runs(store,id).get(0).runId()+"/benchmark",system)
            .andExpect(status().isNotFound());
    }
    @Test void newMiningRequestsRunOnlyEfimAndPersistEightPatterns()throws Exception{
        String key=UUID.randomUUID().toString(),payload=payload(key);
        var created=postJson("/api/system/mining/requests",system,payload).andExpect(status().isAccepted()).andReturn();
        var request=json.readTree(created.getResponse().getContentAsString());long id=request.path("requestId").asLong();
        postJson("/api/system/mining/requests",system,payload).andExpect(status().isAccepted()).andExpect(jsonPath("$.requestId").value(id));
        postJson("/api/system/mining/requests",system,payload.replace("\"snapshotId\":"+snapshot,"\"snapshotId\":"+(snapshot+1))).andExpect(status().isConflict());
        await(id);
        getJson("/api/mining/requests/"+id,merchant).andExpect(jsonPath("$.status").value("COMPLETED")).andExpect(jsonPath("$.comparisonStatus").value("NOT_REQUESTED"));
        var runs=json.readTree(getJson("/api/mining/requests/"+id+"/runs",admin).andReturn().getResponse().getContentAsString());
        assertEquals(1,runs.size());for(var run:runs){
            assertEquals("EFIM",run.path("algorithm").asText());
            long runId=run.path("runId").asLong();assertEquals("COMPLETED",run.path("status").asText());assertEquals(8,run.path("patternCount").asInt());
            getJson("/api/mining/runs/"+runId+"/patterns",merchant).andExpect(jsonPath("$.totalElements").value(8)).andExpect(jsonPath("$.items[0].utility").value(40));
            getJson("/api/system/mining/stores/"+store+"/runs/"+runId+"/benchmark",system).andExpect(status().isNotFound());
            getJson("/api/mining/runs/"+runId,foreign).andExpect(status().isNotFound());
            getJson("/api/mining/runs/"+runId+"/patterns",foreign).andExpect(status().isNotFound());
        }
        assertEquals(8,jdbc.queryForObject("SELECT COUNT(*) FROM high_utility_pattern p JOIN mining_run r ON r.run_id=p.run_id WHERE r.request_id=?",Integer.class,id));
        String before=request.path("inputHash").asText();
        jdbc.update("UPDATE product SET selling_price=999 WHERE store_id=?",store);
        // W2: change the live Store config and add an active season; the frozen request input must not change.
        var changedConfig=new vn.edu.fpt.paspm.utility.UtilityVersionedContracts.WeightV2(new java.math.BigDecimal("0.5"),new java.math.BigDecimal("0.5"),new java.math.BigDecimal("0.5"),30,2,"W2_EXPIRY_SEASON_V1");
        jdbc.update("UPDATE store SET utility_config=? WHERE store_id=?",json.writeValueAsString(changedConfig),store);
        int seasonActor=jdbc.queryForObject("SELECT MIN(user_id) FROM app_user WHERE store_id=?",Integer.class,store);
        jdbc.update("INSERT INTO season(store_id,name,start_date,end_date,weight,created_by,updated_by) VALUES (?,'Mining season','2026-10-01','2026-10-31',0.8,?,?)",store,seasonActor,seasonActor);
        int season=jdbc.queryForObject("SELECT MAX(season_id) FROM season",Integer.class);
        jdbc.update("INSERT INTO product_season(store_id,season_id,product_id,assigned_by) SELECT store_id,?,product_id,? FROM product WHERE store_id=?",season,seasonActor,store);
        // W = 1 + 0.5 * (0.5 * 0 + 0.5 * 0.8) = 1.20 on the unchanged historical base utility 96.
        postJson("/api/utility/preview",merchant,"{\"rangeStart\":\"2026-10-19\",\"rangeEnd\":\"2026-10-19\",\"asOfDate\":\"2026-10-19\"}").andExpect(status().isOk()).andExpect(jsonPath("$.totalWeightedUtility").value(115.2));
        var again=json.readTree(postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString())).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
        assertEquals(before,again.path("inputHash").asText());await(again.path("requestId").asLong());
        // Sanitized executed examples; no JWTs or credentials.
        if(System.getProperty("paspm.f05.export-dir")!=null){
            var dir=java.nio.file.Path.of(System.getProperty("paspm.f05.export-dir"));java.nio.file.Files.createDirectories(dir);
            java.nio.file.Files.writeString(dir.resolve("create_request.json"),payload);
            java.nio.file.Files.writeString(dir.resolve("request_response.json"),getJson("/api/mining/requests/"+id,merchant).andReturn().getResponse().getContentAsString());
            java.nio.file.Files.writeString(dir.resolve("runs_response.json"),runs.toPrettyString());
            long runId=runs.get(0).path("runId").asLong();
            java.nio.file.Files.writeString(dir.resolve("patterns_response.json"),getJson("/api/mining/runs/"+runId+"/patterns",merchant).andReturn().getResponse().getContentAsString());
        }
    }
    @Test void enforcesRolesOwnershipPaginationAndStrictInput()throws Exception{
        mvc.perform(get("/api/mining/requests")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/mining/requests").header("Authorization","Bearer invalid")).andExpect(status().isUnauthorized());
        for(String token:List.of(customer,system))getJson("/api/mining/requests",token).andExpect(status().isForbidden());
        postJson("/api/mining/requests",admin,legacyPayload()).andExpect(status().isForbidden());
        postJson("/api/system/mining/requests",foreign,payload(UUID.randomUUID().toString())).andExpect(status().isForbidden());
        postJson("/api/mining/requests",merchant,legacyPayload()).andExpect(status().isBadRequest());
        postJson("/api/system/mining/requests",admin,payload(UUID.randomUUID().toString())).andExpect(status().isForbidden());
        getJson("/api/mining/requests?page=-1",merchant).andExpect(status().isBadRequest());
        getJson("/api/mining/snapshots?pageSize=101",admin).andExpect(status().isBadRequest());
        getJson("/api/mining/snapshots",merchant).andExpect(jsonPath("$.totalElements").value(1));
        for(String changed:List.of(payload(UUID.randomUUID().toString()).replace("}",",\"algorithms\":[\"EFIM\"]}"),payload(UUID.randomUUID().toString()).replace("\"snapshotId\":"+snapshot,"\"snapshotId\":1.5")))postJson("/api/system/mining/requests",system,changed).andExpect(status().isBadRequest());
        long version=jdbc.queryForObject("SELECT config_version FROM mining_config_head WHERE config_id=1",Long.class);
        mvc.perform(put("/api/system/mining/config").header("Authorization","Bearer "+system).contentType(MediaType.APPLICATION_JSON).content("{\"minUtilMode\":\"ABSOLUTE\",\"minUtilValue\":0,\"expectedVersion\":"+version+"}")).andExpect(status().isBadRequest());
        long id=json.readTree(postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString())).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("requestId").asLong();
        getJson("/api/mining/requests/"+id,foreign).andExpect(status().isNotFound());
        getJson("/api/mining/requests/"+id+"/runs",foreign).andExpect(status().isNotFound());
        getJson("/api/mining/requests",foreign).andExpect(jsonPath("$.totalElements").value(0));await(id);
    }
    @Test void oldScoringMetadataCanBeMinedWithoutRecalculation()throws Exception{
        // H2 JSON is read using the project's established JSON decoder.
        var settings=new vn.edu.fpt.paspm.utility.UtilitySettingsRepository(jdbc,json);
        var frozen=settings.read(jdbc.queryForObject("SELECT config_snapshot FROM utility_snapshot WHERE snapshot_id=?",String.class,snapshot),vn.edu.fpt.paspm.utility.UtilityVersionedContracts.FrozenSettings.class);
        var Z=java.math.BigDecimal.ZERO;
        var legacy=new vn.edu.fpt.paspm.utility.UtilityContracts.WeightConfig(false,false,false,Z,Z,Z,Z,30,1,"F03_LINEAR_V1");
        var legacyFrozen=new vn.edu.fpt.paspm.utility.UtilityMatrixContracts.FrozenConfiguration(legacy,new vn.edu.fpt.paspm.utility.UtilityContracts.LambdaPolicy(Z,new java.math.BigDecimal("0.5"),1),new vn.edu.fpt.paspm.utility.UtilityMatrixContracts.EffectiveCoefficients(Z,Z,Z),frozen.analysisDate(),frozen.source(),6,"HALF_UP","PRODUCT_ID_V1",null);
        jdbc.update("UPDATE utility_snapshot SET config_snapshot=? WHERE snapshot_id=?",json.writeValueAsString(legacyFrozen),snapshot);
        var result=json.readTree(postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString())).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
        assertEquals("F03_LINEAR_V1",result.path("snapshot").path("configuration").path("config").path("scoringVersion").asText());await(result.path("requestId").asLong());
    }
    @Test void systemAdminReadsExplicitStoreSnapshotsRequestsRunsAndPatternsWithoutCrossStoreLeak()throws Exception{
        int other=jdbc.queryForObject("SELECT MAX(store_id) FROM store",Integer.class);assertNotEquals(store,other);
        String base="/api/system/mining/stores/"+store;
        mvc.perform(get(base+"/snapshots")).andExpect(status().isUnauthorized());
        for(String token:List.of(merchant,admin,foreign,customer))for(String path:List.of("/snapshots","/requests","/requests/1","/requests/1/runs","/runs/1/patterns"))getJson(base+path,token).andExpect(status().isForbidden());
        var created=json.readTree(postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString())).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
        long id=created.path("requestId").asLong();await(id);
        var snapshots=json.readTree(getJson(base+"/snapshots?page=0&pageSize=20",system).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertTrue(StreamSupport.stream(snapshots.path("items").spliterator(),false).anyMatch(s->s.path("snapshotId").asInt()==snapshot&&s.path("storeId").asInt()==store&&"READY".equals(s.path("status").asText())));
        assertEquals(0,json.readTree(getJson("/api/system/mining/stores/"+other+"/snapshots",system).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("totalElements").asLong());
        var requests=json.readTree(getJson(base+"/requests",system).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertTrue(StreamSupport.stream(requests.path("items").spliterator(),false).allMatch(r->r.path("storeId").asInt()==store));
        assertTrue(StreamSupport.stream(requests.path("items").spliterator(),false).anyMatch(r->r.path("requestId").asLong()==id));
        assertEquals(0,json.readTree(getJson("/api/system/mining/stores/"+other+"/requests",system).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("totalElements").asLong());
        getJson(base+"/requests/"+id,system).andExpect(status().isOk()).andExpect(jsonPath("$.requestId").value(id)).andExpect(jsonPath("$.status").value("COMPLETED")).andExpect(jsonPath("$.storeId").value(store));
        var runs=json.readTree(getJson(base+"/requests/"+id+"/runs",system).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(1,runs.size(),"new requests run EFIM only");for(var run:runs){assertEquals(id,run.path("requestId").asLong());assertEquals(store,run.path("storeId").asInt());}
        long runId=runs.get(0).path("runId").asLong();
        // decision D1: raw patterns are not released to System Admin; the Store-scoped route stays available to the Store's staff
        getJson(base+"/runs/"+runId+"/patterns?page=0&pageSize=3",system).andExpect(status().isForbidden());
        var tree=json.readTree(getJson("/api/mining/runs/"+runId+"/patterns?page=0&pageSize=3",merchant).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());assertEquals(3,tree.path("items").size());assertEquals(3,tree.path("pageSize").asInt());assertTrue(tree.path("totalElements").asLong()>=3);
        String wrong="/api/system/mining/stores/"+other;
        getJson(wrong+"/requests/"+id,system).andExpect(status().isNotFound());
        getJson(wrong+"/requests/"+id+"/runs",system).andExpect(status().isNotFound());
        getJson(wrong+"/runs/"+runId+"/patterns",system).andExpect(status().isForbidden());
        for(String path:List.of("/snapshots","/requests","/requests/"+id,"/requests/"+id+"/runs"))getJson("/api/system/mining/stores/99999999"+path,system).andExpect(status().isNotFound());
        getJson("/api/system/mining/stores/99999999/runs/"+runId+"/patterns",system).andExpect(status().isForbidden());
        getJson(base+"/requests/99999999",system).andExpect(status().isNotFound());
        for(String query:List.of("?page=-1","?pageSize=0","?pageSize=101"))for(String path:List.of("/snapshots","/requests"))getJson(base+path+query,system).andExpect(status().isBadRequest());
        getJson(base+"/requests/abc",system).andExpect(status().isBadRequest());
        getJson("/api/system/mining/stores/0/requests",system).andExpect(status().isBadRequest());
        // The retired submission route stays closed; benchmark routes are no longer mapped.
        postJson("/api/mining/requests",system,legacyPayload()).andExpect(status().isForbidden());
        getJson("/api/system/mining/stores/"+store+"/runs/"+runId+"/benchmark",system).andExpect(status().isNotFound());
        getJson("/api/mining/requests/"+id,system).andExpect(status().isForbidden());
        getJson("/api/mining/requests/"+id,foreign).andExpect(status().isNotFound());
    }
    @Test void openApiIncludesEveryMiningRoute()throws Exception{
        var spec=json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        // CreateRequest is internal; the exposed bodies are StoreCreateRequest (Merchandiser) and ManualRequest (System Admin).
        assertTrue(spec.path("components").path("schemas").path("StoreCreateRequest").path("properties").has("snapshotId"));
        assertFalse(spec.path("components").path("schemas").path("StoreCreateRequest").path("properties").has("algorithms"));
        assertEquals("int64",spec.path("components").path("schemas").path("RequestView").path("properties").path("totalScaledUtility").path("format").asText());
        assertEquals("integer",spec.path("components").path("schemas").path("RequestView").path("properties").path("totalScaledUtility").path("type").asText());
        assertTrue(spec.path("paths").has("/api/mining/requests/{id}/progress"));
        assertTrue(spec.path("components").path("schemas").path("PatternView").path("properties").path("supportCount").path("type").toString().contains("null"));
        for(String path:List.of("/api/mining/snapshots","/api/mining/requests","/api/mining/requests/{id}","/api/mining/requests/{id}/runs","/api/mining/runs/{id}","/api/mining/runs/{id}/patterns"))assertTrue(spec.path("paths").has(path),path);
        for(String path:List.of("/api/system/mining/stores/{storeId}/snapshots","/api/system/mining/stores/{storeId}/requests","/api/system/mining/stores/{storeId}/requests/{requestId}","/api/system/mining/stores/{storeId}/requests/{requestId}/runs","/api/system/mining/stores/{storeId}/runs/{runId}/patterns"))assertTrue(spec.path("paths").has(path),path);
        assertFalse(spec.path("paths").has("/api/mining/runs/{id}/benchmark"));
        assertFalse(spec.path("paths").has("/api/system/mining/stores/{storeId}/runs/{runId}/benchmark"));
        assertFalse(spec.path("components").path("schemas").path("ManualRequest").path("properties").has("compareAlgorithms"));
        var schemas=spec.path("components").path("schemas");
        assertFalse(schemas.path("ManualRequest").path("properties").has("algorithms"));
        assertFalse(schemas.path("MiningConfigRequest").path("properties").has("algorithm"));
        assertEquals("EFIM",schemas.path("MiningConfigView").path("properties").path("algorithm").path("enum").get(0).asText());
        assertFalse(schemas.path("Request").path("properties").has("compareAlgorithms"));
        assertTrue(schemas.path("View").path("properties").has("compareAlgorithms"));
        assertTrue(schemas.path("OccurrenceView").path("properties").has("compareAlgorithms"));
        assertFalse(spec.path("paths").path("/api/mining/requests").path("post").path("deprecated").asBoolean(),"Merchandiser submission is now supported");
        assertFalse(spec.path("paths").path("/api/mining/requests").path("get").path("deprecated").asBoolean(),"active list route must stay active");
        assertFalse(spec.path("paths").path("/api/system/mining/requests").path("post").path("deprecated").asBoolean(),"System Admin submission is the active route");
    }
    @Autowired MiningRepository miningRepository;
    @Autowired vn.edu.fpt.paspm.utility.UtilitySnapshotRepository snapshotRepository;
    @Autowired MiningInputBuilder inputBuilder;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @Autowired MiningWorker worker;
    @Autowired FrozenEvidenceReader frozenEvidenceReader;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean MiningDispatchLease dispatchLease;
    @Autowired MiningProgressReader progressReader;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean SpmfMiningEngine miningEngine;

    @Test void startupDoesNotInterruptRequestOwnedByAnotherInstance() {
        var request=pending(); long id=request.view().requestId();
        var future=java.sql.Timestamp.from(jdbc.queryForObject("SELECT CURRENT_TIMESTAMP",java.sql.Timestamp.class).toInstant().plusSeconds(120));
        jdbc.update("UPDATE mining_request SET status='RUNNING',lease_owner='other-instance',lease_fence=1,lease_until=? WHERE request_id=?",future,id);
        worker.recover();
        assertEquals("RUNNING",miningRepository.find(store,id).view().status());
        assertTrue(miningRepository.runs(store,id).stream().allMatch(r->r.status().equals("PENDING")));
    }

    @Test void committedRequestIsDiscoveredWithoutEnqueue() throws Exception {
        org.mockito.Mockito.doReturn(new MiningEngine.Output(Map.of(),1,1,"durable-test"))
            .when(miningEngine).execute(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyInt());
        var request=pending();
        await(request.view().requestId());
        assertTrue(miningRepository.runs(store,request.view().requestId()).stream().allMatch(r->r.status().equals("COMPLETED")));
    }

    @Test void reclaimedRequestRejectsStaleRunAndPatternWrites() {
        var request=pending();long id=request.view().requestId();
        var a=dispatchLease.claim(store,id,"test-owner-a",60).orElseThrow();
        var run=miningRepository.runs(store,id).get(0);
        assertTrue(miningRepository.claimRun(a,run.runId()));
        var past=java.sql.Timestamp.from(jdbc.queryForObject("SELECT CURRENT_TIMESTAMP",java.sql.Timestamp.class).toInstant().minusSeconds(1));
        jdbc.update("UPDATE mining_request SET lease_until=? WHERE request_id=?",past,id);
        var b=dispatchLease.claim(store,id,"test-owner-b",60).orElseThrow();
        var staleComplete=assertThrows(org.springframework.dao.InvalidDataAccessApiUsageException.class,()->miningRepository.complete(a,run.runId(),request.input(),new MiningEngine.Output(Map.of(products.get(0).toString(),30),1,1,"stale")));
        assertInstanceOf(IllegalStateException.class,staleComplete.getCause());
        var staleFailure=assertThrows(org.springframework.dao.InvalidDataAccessApiUsageException.class,()->miningRepository.failRun(a,run.runId(),"FAILED","stale"));
        assertInstanceOf(IllegalStateException.class,staleFailure.getCause());
        assertThrows(IllegalStateException.class,()->dispatchLease.terminal(a,"FAILED","BLOCKED"));
        assertEquals("RUNNING",miningRepository.run(store,run.runId()).status());
        assertEquals(0,miningRepository.patterns(store,run.runId(),0,20).totalElements());
        miningRepository.resetAbandonedRuns(b);
        assertEquals("PENDING",miningRepository.run(store,run.runId()).status());
    }

    MiningRepository.Stored pending() {
        var frozen=snapshotRepository.find(store,snapshot);
        var input=inputBuilder.build(frozen,snapshotRepository.page(store,snapshot,0,20000));
        var request=new MiningContracts.CreateRequest(UUID.randomUUID(),snapshot,List.of(MiningEngine.Algorithm.HUI_MINER,MiningEngine.Algorithm.EFIM),MiningContracts.MinUtilMode.ABSOLUTE,new java.math.BigDecimal("30"));
        return new org.springframework.transaction.support.TransactionTemplate(transactions).execute(tx->miningRepository.create(store,frozen.createdBy(),request,"a".repeat(64),frozen,input,30));
    }
    @Test void boundedQueueLeavesExcessWorkForDurableRetry()throws Exception{
        var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call->{entered.countDown();if(!release.await(10,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException();return new MiningEngine.Output(Map.of(),1,1,"controlled-test");}).when(miningEngine).execute(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyInt());
        var ids=new ArrayList<Long>();
        try{
            for(int i=0;i<10;i++){
                var result=json.readTree(postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString())).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
                ageOutDailyQuota(result.path("requestId").asLong());
                if(i==0)assertTrue(entered.await(2,java.util.concurrent.TimeUnit.SECONDS));
                if(i==9)assertEquals("PENDING",result.path("status").asText());
                ids.add(result.path("requestId").asLong());
            }
        } finally { release.countDown(); }
        for(long id:ids)await(id);
    }
    @Test void concurrentDuplicateSubmissionsCreateOnlyOneEfimRun()throws Exception{
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);String body=payload(UUID.randomUUID().toString());
        try{
            var a=pool.submit(()->postJson("/api/system/mining/requests",system,body).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
            var b=pool.submit(()->postJson("/api/system/mining/requests",system,body).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
            long first=json.readTree(a.get(10,java.util.concurrent.TimeUnit.SECONDS)).path("requestId").asLong();long second=json.readTree(b.get(10,java.util.concurrent.TimeUnit.SECONDS)).path("requestId").asLong();
            assertEquals(first,second);await(first);assertEquals(1,miningRepository.runs(store,first).size());
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM mining_request WHERE store_id=?",Integer.class,store));
        } finally {pool.shutdownNow();}
    }
    @Test void historicalProvenanceUsesPersistedVersionsAndMeasurementMethods()throws Exception{
        var request=pending();long id=request.view().requestId();var run=miningRepository.runs(store,id).get(0);
        jdbc.update("UPDATE mining_run SET conversion_version='SAVED_CONVERSION',runtime_method='SAVED_RUNTIME',memory_method='SAVED_MEMORY' WHERE run_id=?",run.runId());
        var read=miningRepository.run(store,run.runId());assertEquals("SAVED_CONVERSION",read.conversionVersion());assertEquals("SAVED_RUNTIME",read.runtimeMethod());assertEquals("SAVED_MEMORY",read.memoryMethod());
    }
    @Test void legacyUnownedRunningRequestIsNotAssumedAbandoned()throws Exception{
        var request=pending();long id=request.view().requestId();
        jdbc.update("UPDATE mining_request SET status='RUNNING' WHERE request_id=?",id);
        var run=miningRepository.runs(store,id).get(0);
        jdbc.update("UPDATE mining_run SET status='RUNNING' WHERE run_id=?",run.runId());
        worker.recover();
        worker.execute(store,id);
        assertEquals("RUNNING",miningRepository.find(store,id).view().status());
        assertEquals("RUNNING",miningRepository.run(store,run.runId()).status());
        assertEquals(0,miningRepository.patterns(store,run.runId(),0,20).totalElements());
    }
    @Test void workerReadsFrozenRequestCopyInsteadOfReloadingMutableSource()throws Exception{
        var request=pending();
        jdbc.update("UPDATE utility_matrix_item SET weighted_utility=weighted_utility+1 WHERE snapshot_id=?",snapshot);
        worker.execute(store,request.view().requestId());
        var completed=miningRepository.find(store,request.view().requestId()).view();
        assertEquals("COMPLETED",completed.status());assertEquals("MATCH",completed.comparisonStatus());assertEquals(96,completed.totalScaledUtility());
        for(var run:miningRepository.runs(store,completed.requestId()))assertEquals(8,run.patternCount());
    }
    @Test void partialPatternWriteRollsBackWithRunStillRunning()throws Exception{
        var request=pending();long id=request.view().requestId();var claim=dispatchLease.claim(store,id,"rollback-test",60).orElseThrow();
        var run=miningRepository.runs(store,id).get(0);miningRepository.claimRun(claim,run.runId());
        var patterns=new LinkedHashMap<String,Integer>();patterns.put(products.get(0).toString(),30);patterns.put("2147483647",30);
        assertThrows(Exception.class,()->miningRepository.complete(claim,run.runId(),request.input(),new MiningEngine.Output(patterns,10,10,"test")));
        assertEquals(0,miningRepository.patterns(store,run.runId(),0,20).totalElements());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pattern_item WHERE store_id=?",Integer.class,store));
        assertEquals("RUNNING",miningRepository.run(store,run.runId()).status());
    }
    @Test void simulatedFailureNotifiesRequesterAndSystemOnce() throws Exception {
        org.mockito.Mockito.doNothing().when(miningEngine).requireAvailable();
        org.mockito.Mockito.doThrow(new SpmfMiningEngine.ExecutionFailure("SPMF_FAILED","Simulated failure"))
            .when(miningEngine).execute(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyInt());
        String body=json.writeValueAsString(Map.of("snapshotId",snapshot,"requestKey",UUID.randomUUID()));
        long id=json.readTree(postJson("/api/mining/requests",merchant,body).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString()).path("requestId").asLong();
        terminal(id);
        var progress = progressReader.get(store,id);
        assertEquals(progress.elapsedMs(),progress.stageElapsedMs());
        assertNotNull(progress.requestElapsedMs());
        assertEquals(progress.requestElapsedMs(),progressReader.get(store,id).requestElapsedMs());
        assertEquals("FAILED",miningRepository.find(store,id).view().status());
        for(String actor:List.of(merchant,system)) {
            String type=actor.equals(merchant) ? "MINING_FAILED" : "ANALYSIS_SYSTEM_ERROR";
            var items=json.readTree(getJson("/api/notifications",actor).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString()).path("items");
            long count=0;
            for(var item:items) if(item.path("entityId").asLong()==id && type.equals(item.path("type").asText())) count++;
            assertEquals(1,count,type);
        }
    }

    @Test void durableFailureAndTimeoutStatusesContainNoPartialPatterns()throws Exception{
        for(String code:List.of("SPMF_FAILED","TIMED_OUT","OUTPUT_LIMIT")){
            org.mockito.Mockito.doThrow(new SpmfMiningEngine.ExecutionFailure(code,"Safe test failure")).when(miningEngine).execute(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyInt());
            long id=json.readTree(postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString())).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("requestId").asLong();
            terminal(id);assertEquals("FAILED",miningRepository.find(store,id).view().status());
            for(var run:miningRepository.runs(store,id)){
                assertEquals(code.equals("TIMED_OUT")?"TIMED_OUT":"FAILED",run.status());assertEquals(code,run.failureCode());assertEquals(0,miningRepository.patterns(store,run.runId(),0,20).totalElements());
                if(code.equals("OUTPUT_LIMIT"))assertEquals(409,assertThrows(vn.edu.fpt.paspm.common.ApiException.class,()->frozenEvidenceReader.read(store,run.runId())).status());
            }
        }
    }
    @Test void comparisonCannotBeRequestedForNewMiningRequests()throws Exception{
        postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString()).replace("}",",\"compareAlgorithms\":true}"))
            .andExpect(status().isBadRequest());
    }
    @Test void invalidSnapshotsFailBeforeDurableRequestIsCreated()throws Exception{
        for(String operation:List.of("UPDATE utility_snapshot SET status='FAILED' WHERE snapshot_id=?","UPDATE utility_snapshot SET total_weighted_utility=97 WHERE snapshot_id=?")){
            jdbc.update(operation,snapshot);postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString())).andExpect(status().isBadRequest());
            jdbc.update("UPDATE utility_snapshot SET status='READY',total_weighted_utility=96 WHERE snapshot_id=?",snapshot);
        }
        postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString()).replace("\"snapshotId\":"+snapshot,"\"snapshotId\":2147483647")).andExpect(status().isNotFound());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM mining_request WHERE store_id=?",Integer.class,store));
    }
    @Test void databasePreventsCrossStorePatternItems()throws Exception{
        var request=pending();long id=request.view().requestId();var claim=dispatchLease.claim(store,id,"isolation-test",60).orElseThrow();var run=miningRepository.runs(store,id).get(0);miningRepository.claimRun(claim,run.runId());
        miningRepository.complete(claim,run.runId(),request.input(),new MiningEngine.Output(Map.of(products.get(0).toString(),30),10,10,"test"));
        int foreignStore=jdbc.queryForObject("SELECT MAX(store_id) FROM store",Integer.class);
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->jdbc.update("INSERT INTO pattern_item(pattern_id,store_id,product_id,algorithm_item_id) SELECT pattern_id,?, ?,2 FROM high_utility_pattern WHERE run_id=?",foreignStore,products.get(1),run.runId()));
    }
    @Test void unavailableRuntimeRejectsNewWorkAndPreservesReadableHistory()throws Exception{
        var existing=pending();jdbc.update("UPDATE mining_request SET status='FAILED' WHERE request_id=?",existing.view().requestId());
        org.mockito.Mockito.doThrow(new vn.edu.fpt.paspm.common.ApiException(503,"SPMF_JAVA_VERSION_UNSUPPORTED: Configure a Java 25 child"))
            .when(miningEngine).requireAvailable();
        postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString())).andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.startsWith("SPMF_JAVA_VERSION_UNSUPPORTED:")));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM mining_request WHERE store_id=?",Integer.class,store));
        getJson("/api/mining/requests/"+existing.view().requestId(),merchant).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("FAILED"));
    }
    @Test void validEmptyResultIsCompletedWithZeroPatterns()throws Exception{
        configure(100);
        var body=payload(UUID.randomUUID().toString());
        long id=json.readTree(postJson("/api/system/mining/requests",system,body).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("requestId").asLong();await(id);
        for(var run:miningRepository.runs(store,id)){assertEquals(0,run.patternCount());assertEquals("COMPLETED",run.status());}
    }
    void terminal(long id)throws Exception{long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20);while(System.nanoTime()<end){if(!List.of("PENDING","RUNNING").contains(miningRepository.find(store,id).view().status()))return;Thread.sleep(20);}fail("Request never terminated");}
    void await(long id)throws Exception{long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20);while(System.nanoTime()<end){String s=jdbc.queryForObject("SELECT status FROM mining_request WHERE request_id=?",String.class,id);if(!List.of("PENDING","RUNNING").contains(s)){assertEquals("COMPLETED",s);return;}Thread.sleep(20);}fail("Mining timed out waiting for request "+id);}
    String legacyPayload() { return "{\"requestKey\":\""+UUID.randomUUID()+"\",\"snapshotId\":"+snapshot+",\"algorithms\":[\"HUI_MINER\"],\"minUtilMode\":\"ABSOLUTE\",\"minUtilValue\":30}"; }
    @Test void scalarProgressPreservesStoreIsolationAndDoesNotParseFrozenJson() throws Exception {
        var request=pending();long id=request.view().requestId();
        jdbc.update("UPDATE mining_request SET frozen_input='{}',utility_config_snapshot='{}' WHERE request_id=?",id);
        String path="/api/mining/requests/"+id+"/progress";
        getJson(path,merchant).andExpect(status().isOk()).andExpect(jsonPath("$.stage").value("QUEUED"))
            .andExpect(jsonPath("$.attemptNo").value(0));
        getJson(path,admin).andExpect(status().isOk());
        getJson(path,foreign).andExpect(status().isNotFound());
        getJson(path,system).andExpect(status().isForbidden());
        getJson("/api/system/mining/stores/"+store+"/requests/"+id+"/progress",system).andExpect(status().isOk());
    }
    /** DEC-20261119-05: sub-đồng precision overflows the exact input; the request is accepted in whole-đồng mode end to end. */
    @Test void subDongOverflowIsMinedInWholeDongModeAndExposedAdditively() throws Exception {
        jdbc.update("INSERT INTO store(name) VALUES (?)","Whole dong "+UUID.randomUUID());int big=jdbc.queryForObject("SELECT MAX(store_id) FROM store",Integer.class);
        String bigMerchant=token("MERCHANDISER",big);
        var ids=new ArrayList<Integer>();
        for(String sku:List.of("W1","W2")){
            jdbc.update("INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status) VALUES (?,?,'Large','each',FALSE,100,0,'ACTIVE')",big,sku);
            ids.add(jdbc.queryForObject("SELECT MAX(product_id) FROM product",Integer.class));
        }
        String[][] baskets={{"0","1073741823.40"},{"0","1073741823.40"},{"1","0.20"}};
        for(var basket:baskets){
            String key=UUID.randomUUID().toString();
            jdbc.update("INSERT INTO sales_transaction(store_id,source_system,source_order_id,occurred_at,status,f03_eligible,total_amount,content_sha256) VALUES (?,'TEST',?,'2026-10-19 00:00:00','COMPLETED',TRUE,1,?)",big,key,"b".repeat(64));
            int tx=jdbc.queryForObject("SELECT transaction_id FROM sales_transaction WHERE store_id=? AND source_order_id=?",Integer.class,big,key);
            jdbc.update("INSERT INTO transaction_item(store_id,transaction_id,product_id,quantity,unit_price,unit_cost) VALUES (?,?,?,1,?,0)",big,tx,ids.get(Integer.parseInt(basket[0])),new java.math.BigDecimal(basket[1]));
        }
        var created=postJson("/api/utility/snapshots",bigMerchant,"{\"rangeStart\":\"2026-10-19\",\"rangeEnd\":\"2026-10-19\",\"asOfDate\":\"2026-10-19\"}").andExpect(status().isCreated()).andReturn();
        int bigSnapshot=json.readTree(created.getResponse().getContentAsString()).path("snapshotId").asInt();
        configure(1);
        var accepted=json.readTree(postJson("/api/mining/requests",bigMerchant,json.writeValueAsString(Map.of("snapshotId",bigSnapshot,"requestKey",UUID.randomUUID().toString())))
            .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
        long id=accepted.path("requestId").asLong();
        assertEquals(MiningInputBuilder.WHOLE_UNIT_VERSION,accepted.path("conversionVersion").asText());
        assertEquals("WHOLE_UNIT_HALF_UP",accepted.path("conversionMode").asText());
        assertEquals(1,accepted.path("roundingUnit").asInt());
        assertEquals(0,accepted.path("utilityScale").asInt());assertEquals(1,accepted.path("divisor").asLong());
        assertEquals(2147483646L,accepted.path("totalScaledUtility").asLong(),"rounded items: 1,073,741,823 x 2 + 0");
        await(id);
        var run=json.readTree(getJson("/api/mining/requests/"+id+"/runs",bigMerchant).andReturn().getResponse().getContentAsString()).get(0);
        assertEquals("COMPLETED",run.path("status").asText());
        assertEquals("WHOLE_UNIT_HALF_UP",run.path("conversionMode").asText());assertEquals(1,run.path("roundingUnit").asInt());
        long runId=run.path("runId").asLong();
        var patterns=json.readTree(getJson("/api/mining/runs/"+runId+"/patterns",bigMerchant).andReturn().getResponse().getContentAsString());
        assertEquals(0,new java.math.BigDecimal("2147483646").compareTo(patterns.path("items").get(0).path("utility").decimalValue()),"pattern utility is whole đồng");
        var source=frozenEvidenceReader.read(big,runId);
        assertEquals(run.path("patternCount").asInt(),source.patterns().size());
        // The exact request of the default Store stays lossless and shows the mode additively.
        var exact=json.readTree(postJson("/api/mining/requests",merchant,json.writeValueAsString(Map.of("snapshotId",snapshot,"requestKey",UUID.randomUUID().toString())))
            .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
        assertEquals(MiningInputBuilder.VERSION,exact.path("conversionVersion").asText());
        assertEquals("LOSSLESS",exact.path("conversionMode").asText());assertTrue(exact.path("roundingUnit").isNull());
        String frozen=jdbc.queryForObject("SELECT frozen_input FROM mining_request WHERE request_id=?",String.class,exact.path("requestId").asLong());
        assertFalse(frozen.contains("conversionMode"),"lossless frozen JSON keeps its pre-DEC-20261119-05 shape");
        await(exact.path("requestId").asLong());
    }
    @Test void merchantSubmissionUsesCurrentPolicyAndRejectsOverrides() throws Exception {
        String key=UUID.randomUUID().toString();
        String body=json.writeValueAsString(Map.of("snapshotId",snapshot,"requestKey",key));
        var accepted=json.readTree(postJson("/api/mining/requests",merchant,body).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
        long id=accepted.path("requestId").asLong();
        assertEquals(1,accepted.path("algorithms").size());
        assertEquals("MERCHANDISER",jdbc.queryForObject("SELECT r.code FROM app_user u JOIN role r ON r.role_id=u.role_id WHERE u.user_id=?",String.class,accepted.path("requestedBy").asInt()));
        assertEquals(jdbc.queryForObject("SELECT config_version FROM mining_config_head WHERE config_id=1",Long.class),jdbc.queryForObject("SELECT config_version FROM mining_request WHERE request_id=?",Long.class,id));
        assertEquals(30,accepted.path("minUtilValue").asInt());
        postJson("/api/mining/requests",merchant,body).andExpect(status().isAccepted()).andExpect(jsonPath("$.requestId").value(id));
        postJson("/api/mining/requests",merchant,body.replace("\"snapshotId\":"+snapshot,"\"snapshotId\":2147483647")).andExpect(status().isConflict());
        postJson("/api/mining/requests",foreign,body).andExpect(status().isNotFound());
        postJson("/api/mining/requests",admin,body).andExpect(status().isForbidden());
        postJson("/api/mining/requests",merchant,body.replace("}",",\"compareAlgorithms\":true}")).andExpect(status().isBadRequest());
        getJson("/api/mining/requests/"+id+"/progress",merchant).andExpect(status().isOk());
        await(id);
    }
    @Test void progressStageSequenceForEfimOnlyRequestAndTimeout() throws Exception {
        org.mockito.Mockito.clearInvocations(dispatchLease);
        org.mockito.Mockito.doAnswer(call->{
            call.callRealMethod();
            MiningDispatchLease.Claim claim=call.getArgument(0);
            String stage=call.getArgument(1);
            var observed=progressReader.get(claim.storeId(),claim.requestId());
            assertEquals(stage,observed.stage());
            assertNotNull(observed.elapsedMs());assertTrue(observed.elapsedMs()>=0);
            if(stage.equals("RUNNING")){assertEquals(60000L,observed.timeoutMs());assertEquals("EFIM",observed.algorithm());}
            else assertNull(observed.timeoutMs());
            if(stage.equals("SAVING"))assertEquals(1,observed.completedSteps());
            return null;
        }).when(dispatchLease).stage(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.nullable(Long.class));
        long id=json.readTree(postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString())).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("requestId").asLong();
        await(id);
        var calls=org.mockito.Mockito.mockingDetails(dispatchLease).getInvocations().stream()
            .filter(x->x.getMethod().getName().equals("stage")&&((MiningDispatchLease.Claim)x.getArgument(0)).requestId()==id)
            .map(x->(String)x.getArgument(1)).toList();
        assertEquals(List.of("RUNNING","SAVING"),calls);
        getJson("/api/mining/requests/"+id+"/progress",merchant).andExpect(status().isOk())
            .andExpect(jsonPath("$.stage").value("COMPLETED")).andExpect(jsonPath("$.totalSteps").value(2))
            .andExpect(jsonPath("$.completedSteps").value(2)).andExpect(jsonPath("$.percent").value(100));
        org.mockito.Mockito.doCallRealMethod().when(dispatchLease).stage(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.nullable(Long.class));
        org.mockito.Mockito.doThrow(new SpmfMiningEngine.ExecutionFailure("TIMED_OUT","Safe timeout fixture")).when(miningEngine).execute(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyInt());
        long failedId=json.readTree(postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString())).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("requestId").asLong();
        terminal(failedId);
        getJson("/api/mining/requests/"+failedId+"/progress",merchant).andExpect(status().isOk())
            .andExpect(jsonPath("$.stage").value("FAILED")).andExpect(jsonPath("$.comparisonStatus").value("NOT_REQUESTED"))
            .andExpect(jsonPath("$.percent").value(0));
    }
    @Test void loweredLambdaMaximumBlocksOnlyNewMerchantRequestsAndPreservesSnapshots() throws Exception {
        var policyBefore=jdbc.queryForMap("SELECT config_value,config_version FROM system_configuration WHERE config_key='UTILITY_LAMBDA_POLICY'");
        String frozen=jdbc.queryForObject("SELECT config_snapshot FROM utility_snapshot WHERE snapshot_id=?",String.class,snapshot);
        var node=json.readTree(frozen);if(node.isTextual())node=json.readTree(node.asText());
        // Default lambda may be zero; create a valid immutable test fixture through F03 with all criteria disabled.
        String config="{\"alpha\":0.5,\"beta\":0.5,\"lambda\":0.4}";
        mvc.perform(put("/api/utility/config").header("Authorization","Bearer "+merchant).contentType(MediaType.APPLICATION_JSON).content(config)).andExpect(status().isOk());
        snapshot=json.readTree(postJson("/api/utility/snapshots",merchant,"{\"rangeStart\":\"2026-10-19\",\"rangeEnd\":\"2026-10-19\",\"asOfDate\":\"2026-10-19\"}").andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("snapshotId").asInt();
        String before=jdbc.queryForObject("SELECT config_snapshot FROM utility_snapshot WHERE snapshot_id=?",String.class,snapshot);
        String body=json.writeValueAsString(Map.of("snapshotId",snapshot,"requestKey",UUID.randomUUID()));
        long existing=json.readTree(postJson("/api/mining/requests",merchant,body).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("requestId").asLong();await(existing);
        try {
            jdbc.update("UPDATE system_configuration SET config_value=? WHERE config_key='UTILITY_LAMBDA_POLICY'","{\"scoringVersion\":\"W2_EXPIRY_SEASON_V1\",\"lambdaMax\":0.2}");
            postJson("/api/mining/requests",merchant,json.writeValueAsString(Map.of("snapshotId",snapshot,"requestKey",UUID.randomUUID()))).andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("The lambda policy changed: this snapshot exceeds the current lambda maximum. Create a new snapshot within the current permitted range before submitting mining."));
            postJson("/api/mining/requests",merchant,body).andExpect(status().isAccepted()).andExpect(jsonPath("$.requestId").value(existing));
            long systemRequest=json.readTree(postJson("/api/system/mining/requests",system,payload(UUID.randomUUID().toString())).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("requestId").asLong();await(systemRequest);
            assertEquals(before,jdbc.queryForObject("SELECT config_snapshot FROM utility_snapshot WHERE snapshot_id=?",String.class,snapshot));
        } finally {
            jdbc.update("UPDATE system_configuration SET config_value=?,config_version=? WHERE config_key='UTILITY_LAMBDA_POLICY'",policyBefore.get("config_value"),policyBefore.get("config_version"));
        }
    }
    void configure(int value) throws Exception {
        long version=jdbc.queryForObject("SELECT config_version FROM mining_config_head WHERE config_id=1",Long.class);
        String body="{\"minUtilMode\":\"ABSOLUTE\",\"minUtilValue\":"+value+",\"expectedVersion\":"+version+"}";
        mvc.perform(put("/api/system/mining/config").header("Authorization","Bearer "+system).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
    }
    String payload(String key){return "{\"requestKey\":\""+key+"\",\"storeId\":"+store+",\"snapshotId\":"+snapshot+"}";}
    void ageOutDailyQuota(long requestId){
        jdbc.update("UPDATE mining_request SET created_at=? WHERE request_id=?",
                java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(2))),requestId);
    }
    String token(String role,Integer s){var u=users.createPendingUser("Mining QA",UUID.randomUUID()+"@example.test",role,s,null,null);jdbc.update("UPDATE app_user SET status='ACTIVE',email_verified_at=CURRENT_TIMESTAMP WHERE user_id=?",u.id());return auth.token(users.findById(u.id())).accessToken();}
    int systemUserId(){return jdbc.queryForObject("""
            SELECT u.user_id FROM app_user u JOIN role r ON r.role_id=u.role_id
            WHERE r.code='SYSTEM_ADMIN' AND u.store_id IS NULL
            ORDER BY u.user_id DESC LIMIT 1
            """,Integer.class);}
    org.springframework.test.web.servlet.ResultActions postJson(String path,String token,String body)throws Exception{return mvc.perform(post(path).header("Authorization","Bearer "+token).contentType(MediaType.APPLICATION_JSON).content(body));}
    org.springframework.test.web.servlet.ResultActions getJson(String path,String token)throws Exception{return mvc.perform(get(path).header("Authorization","Bearer "+token));}
}
