package vn.edu.fpt.paspm.layout;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * DEC-20261130-04: V35 only adds the nullable campaign.source_mining_run_id (+ Store-safe FK, index). Campaigns that
 * already exist keep every value and get NULL (legacy, never fabricated provenance).
 */
class CampaignSourceRunV35MigrationTest {
    @Test void v35AddsTheNullableSourceRunWithoutTouchingExistingCampaigns() {
        verify("jdbc:h2:mem:campaign_v35_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
    }

    static void verify(String url, String user, String password) {
        Flyway.configure().dataSource(url, user, password).target("34").load().migrate();
        var db = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        int store = store(db, "V35 store");
        int otherStore = store(db, "V35 other store");
        int actor = user(db, store);
        int snapshot = snapshot(db, store, actor);
        int otherSnapshot = snapshot(db, otherStore, user(db, otherStore));
        long run = run(db, store, snapshot, actor);
        long foreignRun = run(db, otherStore, otherSnapshot, user(db, otherStore));
        for (String status : List.of("DRAFT", "ENDED")) {
            db.update("INSERT INTO campaign(store_id,utility_snapshot_id,name,created_by,status) VALUES (?,?,?,?,?)",
                    store, snapshot, "Existing " + status, actor, status);
        }
        List<Map<String, Object>> before = db.queryForList("SELECT * FROM campaign ORDER BY campaign_id");
        var checksums = db.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE success=TRUE ORDER BY installed_rank");

        var latest = Flyway.configure().dataSource(url, user, password).load();
        assertTrue(latest.migrate().migrationsExecuted >= 1, "V35 must be pending after V34");
        latest.validate();
        assertEquals(checksums, db.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE success=TRUE ORDER BY installed_rank")
                .stream().filter(row -> row.get("version") == null || Integer.parseInt(String.valueOf(row.get("version"))) < 35).toList(),
                "V1-V34 checksums are unchanged");
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE version='35' AND success=TRUE", Integer.class));

        List<Map<String, Object>> after = db.queryForList("SELECT * FROM campaign ORDER BY campaign_id");
        assertEquals(before.size(), after.size());
        for (int i = 0; i < before.size(); i++) {
            for (var column : before.get(i).entrySet()) assertEquals(column.getValue(), after.get(i).get(column.getKey()), column.getKey());
            assertTrue(after.get(i).containsKey("source_mining_run_id"));
            assertNull(after.get(i).get("source_mining_run_id"), "legacy campaigns are never given a fabricated provenance");
        }

        long campaign = ((Number) after.get(0).get("campaign_id")).longValue();
        assertThrows(Exception.class, () -> db.update("UPDATE campaign SET source_mining_run_id=? WHERE campaign_id=?", foreignRun, campaign),
                "a campaign cannot point at another Store's run");
        assertThrows(Exception.class, () -> db.update("UPDATE campaign SET source_mining_run_id=987654321 WHERE campaign_id=?", campaign),
                "the run must exist");
        assertEquals(1, db.update("UPDATE campaign SET source_mining_run_id=? WHERE campaign_id=?", run, campaign));
        assertEquals(0, latest.migrate().migrationsExecuted);
    }

    private static int store(JdbcTemplate db, String name) {
        db.update("INSERT INTO store(name) VALUES (?)", name);
        return db.queryForObject("SELECT MAX(store_id) FROM store", Integer.class);
    }

    private static int user(JdbcTemplate db, int store) {
        db.update("INSERT INTO app_user(store_id,role_id,email,name,status) VALUES (?,(SELECT role_id FROM role WHERE code='MERCHANDISER'),?,'V35 user','ACTIVE')",
                store, "v35-" + UUID.randomUUID() + "@example.test");
        return db.queryForObject("SELECT MAX(user_id) FROM app_user", Integer.class);
    }

    private static int snapshot(JdbcTemplate db, int store, int actor) {
        db.update("INSERT INTO utility_snapshot(store_id,created_by,range_start,range_end,as_of_date,config_snapshot,source_hash,matrix_hash,"
                + "total_weighted_utility,rounding_scale,status) VALUES (?,?,CURRENT_DATE,CURRENT_DATE,CURRENT_DATE,'{}',?,?,0,6,'READY')",
                store, actor, "a".repeat(64), "b".repeat(64));
        return db.queryForObject("SELECT MAX(snapshot_id) FROM utility_snapshot", Integer.class);
    }

    private static long run(JdbcTemplate db, int store, int snapshot, int actor) {
        db.update("INSERT INTO mining_request(store_id,requested_by,utility_snapshot_id,request_key,payload_hash,algorithms,min_util_mode,min_util_value,"
                + "min_util_spmf,input_snapshot_hash,frozen_input,utility_config_snapshot,status,comparison_status) "
                + "VALUES (?,?,?,?,?,'EFIM','PERCENTAGE',0.5,1,?,'{}','{}','COMPLETED','NOT_REQUESTED')",
                store, actor, snapshot, UUID.randomUUID().toString(), "c".repeat(64), "d".repeat(64));
        long request = db.queryForObject("SELECT MAX(request_id) FROM mining_request", Long.class);
        db.update("INSERT INTO mining_run(store_id,request_id,algorithm,library_version,conversion_version,memory_method,runtime_method,status) "
                + "VALUES (?,?,'EFIM','SPMF_2.67a','TEST','test','test','COMPLETED')", store, request);
        return db.queryForObject("SELECT MAX(run_id) FROM mining_run", Long.class);
    }
}
