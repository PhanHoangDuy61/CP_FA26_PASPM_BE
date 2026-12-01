package vn.edu.fpt.paspm.recommendation;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vn.edu.fpt.paspm.deployment.MySqlTestDatabase;

@EnabledIfSystemProperty(named="paspm.test.mysql",matches="true")
class RecommendationMigrationTest {
    @Test void freshMySqlMigratesAllElevenVersions() {
        var db=MySqlTestDatabase.create();var flyway=Flyway.configure().dataSource(db.url(),db.user(),db.password()).load();
        int expectedPending=flyway.info().pending().length;
        assertTrue(expectedPending>0);assertEquals(expectedPending,flyway.migrate().migrationsExecuted);flyway.validate();
        assertEquals(0,flyway.info().pending().length);
        assertEquals(flyway.info().all()[flyway.info().all().length-1].getVersion(),flyway.info().current().getVersion());
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(db.url(),db.user(),db.password()));
        for(String table:List.of("recommendation","recommendation_item","recommendation_source","recommendation_review_history","recommendation_rule_config"))
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class));
    }
    @Test void mysqlV9UpgradePreservesHistoricalSnapshotAndStoreConfiguration() {
        var db=MySqlTestDatabase.create();var old=Flyway.configure().dataSource(db.url(),db.user(),db.password()).target("9").load();assertEquals(9,old.migrate().migrationsExecuted);
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(db.url(),db.user(),db.password()));
        jdbc.update("INSERT INTO store(name,utility_config) VALUES ('F06 historical upgrade','{\"version\":7,\"legacy\":true}')");
        int store=jdbc.queryForObject("SELECT MAX(store_id) FROM store",Integer.class);
        jdbc.update("INSERT INTO app_user(store_id,role_id,email,name,status) VALUES (?,(SELECT role_id FROM role WHERE code='MERCHANDISER'),'migration@example.test','Migration','ACTIVE')",store);
        int user=jdbc.queryForObject("SELECT MAX(user_id) FROM app_user",Integer.class);
        jdbc.update("INSERT INTO utility_snapshot(store_id,created_by,range_start,range_end,as_of_date,config_snapshot,source_hash,matrix_hash,total_weighted_utility,rounding_scale,status) VALUES (?,?,CURRENT_DATE,CURRENT_DATE,CURRENT_DATE,'{\"legacy\":true}',?,?,123,6,'READY')",store,user,"a".repeat(64),"b".repeat(64));
        String configuration=jdbc.queryForObject("SELECT utility_config FROM store WHERE store_id=?",String.class,store);
        String snapshot=jdbc.queryForObject("SELECT config_snapshot FROM utility_snapshot WHERE store_id=?",String.class,store);
        var current=Flyway.configure().dataSource(db.url(),db.user(),db.password()).load();int expectedPending=current.info().pending().length;
        assertTrue(expectedPending>0);assertEquals(expectedPending,current.migrate().migrationsExecuted);current.validate();
        assertEquals(0,current.info().pending().length);
        assertEquals(current.info().all()[current.info().all().length-1].getVersion(),current.info().current().getVersion());
        // Live Store config is converted by V25 (owner rule 2026-11-15); the old value is kept as migration evidence.
        assertTrue(jdbc.queryForObject("SELECT utility_config FROM store WHERE store_id=?",String.class,store).contains("W2_EXPIRY_SEASON_V1"));
        assertTrue(jdbc.queryForObject("SELECT old_value FROM utility_weight_v2_conversion WHERE subject='STORE' AND store_id=?",String.class,store).replace(" ","").contains("\"version\":7"));
        assertEquals(snapshot,jdbc.queryForObject("SELECT config_snapshot FROM utility_snapshot WHERE store_id=?",String.class,store));
        assertEquals(123,jdbc.queryForObject("SELECT total_weighted_utility FROM utility_snapshot WHERE store_id=?",Integer.class,store));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM recommendation",Integer.class));
    }

    @Test void v36MakesReviewReasonOptionalAndPreservesExistingReviewHistory() {
        var db=MySqlTestDatabase.create();
        Flyway.configure().dataSource(db.url(),db.user(),db.password()).target("35").load().migrate();
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(db.url(),db.user(),db.password()));
        jdbc.update("INSERT INTO store(name) VALUES ('F06 optional reason migration')");
        int store=jdbc.queryForObject("SELECT MAX(store_id) FROM store",Integer.class);
        jdbc.update("INSERT INTO app_user(store_id,role_id,email,name,status) VALUES (?,(SELECT role_id FROM role WHERE code='MERCHANDISER'),'optional-reason@example.test','Migration','ACTIVE')",store);
        int user=jdbc.queryForObject("SELECT MAX(user_id) FROM app_user",Integer.class);
        jdbc.update("INSERT INTO utility_snapshot(store_id,created_by,range_start,range_end,as_of_date,config_snapshot,source_hash,matrix_hash,total_weighted_utility,rounding_scale,status) VALUES (?,?,CURRENT_DATE,CURRENT_DATE,CURRENT_DATE,'{}',?,?,0,6,'READY')",store,user,"a".repeat(64),"b".repeat(64));
        int snapshot=jdbc.queryForObject("SELECT MAX(snapshot_id) FROM utility_snapshot WHERE store_id=?",Integer.class,store);
        String eligibility="{}";
        jdbc.update("INSERT INTO recommendation(store_id,utility_snapshot_id,identity_hash,canonical_key,type,utility,rule_version,policy_version,policy_snapshot,evidence,generation_eligibility,explanation,review_status,version,created_by,reviewed_by,reviewed_at,review_reason) VALUES (?,?,?,?,'BANNER',1,'F06_RULES_V1_1',1,'{}','{}','{}','[]','APPROVED',2,?,?,CURRENT_TIMESTAMP,'Legacy note')",store,snapshot,"c".repeat(64),"{1}",user,user);
        long recommendation=jdbc.queryForObject("SELECT MAX(recommendation_id) FROM recommendation WHERE store_id=?",Long.class,store);
        jdbc.update("INSERT INTO recommendation_review_history(recommendation_id,store_id,old_status,new_status,reviewed_by,reason,resulting_version,eligibility_check) VALUES (?,?,'PENDING_REVIEW','APPROVED',?,'Legacy note',2,?)",recommendation,store,user,eligibility);

        Flyway.configure().dataSource(db.url(),db.user(),db.password()).load().migrate();

        assertEquals("Legacy note",jdbc.queryForObject("SELECT review_reason FROM recommendation WHERE store_id=? AND recommendation_id=?",String.class,store,recommendation));
        assertEquals("Legacy note",jdbc.queryForObject("SELECT reason FROM recommendation_review_history WHERE store_id=? AND recommendation_id=?",String.class,store,recommendation));
        assertEquals(2,jdbc.queryForObject("SELECT version FROM recommendation WHERE store_id=? AND recommendation_id=?",Integer.class,store,recommendation));
        assertNotNull(jdbc.queryForObject("SELECT reviewed_by FROM recommendation WHERE store_id=? AND recommendation_id=?",Integer.class,store,recommendation));
        assertNotNull(jdbc.queryForObject("SELECT reviewed_at FROM recommendation WHERE store_id=? AND recommendation_id=?",java.sql.Timestamp.class,store,recommendation));
        assertEquals(eligibility,jdbc.queryForObject("SELECT eligibility_check FROM recommendation_review_history WHERE store_id=? AND recommendation_id=?",String.class,store,recommendation));
        jdbc.update("UPDATE recommendation SET review_reason=NULL WHERE store_id=? AND recommendation_id=?",store,recommendation);
        jdbc.update("UPDATE recommendation_review_history SET reason=NULL WHERE store_id=? AND recommendation_id=?",store,recommendation);
        assertNull(jdbc.queryForObject("SELECT review_reason FROM recommendation WHERE store_id=? AND recommendation_id=?",String.class,store,recommendation));
        assertNull(jdbc.queryForObject("SELECT reason FROM recommendation_review_history WHERE store_id=? AND recommendation_id=?",String.class,store,recommendation));
    }
}
