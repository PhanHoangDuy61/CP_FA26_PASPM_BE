package vn.edu.fpt.paspm.recommendation;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;
import vn.edu.fpt.paspm.recommendation.RecommendationSummaryContracts.*;

/** Stored result of each generation (V44), so skip reasons survive the HTTP response. */
@Repository
public class RecommendationGenerationRepository {
    private final JdbcTemplate jdbc;
    public RecommendationGenerationRepository(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public record TypeResult(int created,int reused,int skippedGroups,int skippedChecks,List<RecSkipReason> reasons) {}

    /** The last stored result of every type; a type that was never generated is absent. */
    public Map<RecType,TypeResult> latestByType(int store,long run) {
        var generations=new EnumMap<RecType,Long>(RecType.class);
        jdbc.query("SELECT t.type,MAX(t.generation_id) FROM recommendation_generation_type t JOIN recommendation_generation g ON g.store_id=t.store_id AND g.generation_id=t.generation_id WHERE g.store_id=? AND g.run_id=? GROUP BY t.type",
            (org.springframework.jdbc.core.RowCallbackHandler)r->generations.put(RecType.valueOf(r.getString(1)),r.getLong(2)),store,run);
        var results=new EnumMap<RecType,TypeResult>(RecType.class);
        generations.forEach((type,generation)->{
            var reasons=jdbc.query("SELECT reason,group_count,check_count FROM recommendation_generation_skip WHERE store_id=? AND generation_id=? AND type=? ORDER BY group_count DESC,reason",
                (r,n)->new RecSkipReason(r.getString(1),r.getInt(2),r.getInt(3)),store,generation,type.name());
            results.put(type,jdbc.queryForObject("SELECT created_count,reused_count,skipped_group_count,skipped_check_count FROM recommendation_generation_type WHERE store_id=? AND generation_id=? AND type=?",
                (r,n)->new TypeResult(r.getInt(1),r.getInt(2),r.getInt(3),r.getInt(4),reasons),store,generation,type.name()));
        });
        return results;
    }
    public RecGenerationInfo latest(int store,long run) {
        return jdbc.query("SELECT created_at,policy_version,rule_version FROM recommendation_generation WHERE store_id=? AND run_id=? ORDER BY generation_id DESC LIMIT 1",
            (r,n)->new RecGenerationInfo(r.getTimestamp(1).toInstant(),r.getLong(2),r.getString(3)),store,run).stream().findFirst().orElse(null);
    }
    /** Types already generated for this run with exactly these rules; the frozen input cannot change, so repeating them changes nothing. */
    public Set<RecType> generatedTypes(int store,long run,RecPolicy policy) {
        return new HashSet<>(jdbc.query("SELECT DISTINCT t.type FROM recommendation_generation_type t JOIN recommendation_generation g ON g.store_id=t.store_id AND g.generation_id=t.generation_id WHERE g.store_id=? AND g.run_id=? AND g.policy_version=? AND g.rule_version=?",
            (r,n)->RecType.valueOf(r.getString(1)),store,run,policy.version(),policy.ruleVersion()));
    }
    public void save(int store,long run,int actor,RecPolicy policy,int minedGroups,Map<RecType,TypeResult> results) {
        var holder=new GeneratedKeyHolder();
        jdbc.update(c->{
            var ps=c.prepareStatement("INSERT INTO recommendation_generation(store_id,run_id,policy_version,rule_version,mined_group_count,created_by) VALUES (?,?,?,?,?,?)",new String[]{"generation_id"});
            ps.setInt(1,store);ps.setLong(2,run);ps.setLong(3,policy.version());ps.setString(4,policy.ruleVersion());ps.setInt(5,minedGroups);ps.setInt(6,actor);
            return ps;
        },holder);
        long generation=Objects.requireNonNull(holder.getKey()).longValue();
        results.forEach((type,result)->{
            jdbc.update("INSERT INTO recommendation_generation_type(generation_id,store_id,type,created_count,reused_count,skipped_group_count,skipped_check_count) VALUES (?,?,?,?,?,?,?)",
                generation,store,type.name(),result.created(),result.reused(),result.skippedGroups(),result.skippedChecks());
            for(var reason:result.reasons())jdbc.update("INSERT INTO recommendation_generation_skip(generation_id,store_id,type,reason,group_count,check_count) VALUES (?,?,?,?,?,?)",
                generation,store,type.name(),reason.reason(),reason.groups(),reason.checks());
        });
    }
}
