package vn.edu.fpt.paspm.recommendation;

import java.sql.*;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.utility.UtilityContracts.PrioritySource;
import vn.edu.fpt.paspm.utility.UtilitySettingsRepository;
import vn.edu.fpt.paspm.utility.UtilityVersionedContracts.FrozenSettings;
import static vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;
import vn.edu.fpt.paspm.recommendation.RecommendationVersionedContracts.EligibilityEvidence;

@Repository
public class RecommendationRepository {
    private static final int RELATION_BATCH_SIZE=500;
    private final JdbcTemplate jdbc;private final UtilitySettingsRepository json;
    public RecommendationRepository(JdbcTemplate jdbc,UtilitySettingsRepository json){this.jdbc=jdbc;this.json=json;}
    public record Stored(long id,int store,int snapshot,String key,RecType type,List<Integer> products,Integer anchor,
        java.math.BigDecimal utility,ReviewStatus status,long version,RecPolicy policy,TransactionEvidence.Evidence evidence,
        EligibilityEvidence eligibility,List<String> explanation,Integer reviewer,Instant reviewedAt,String reason,Instant createdAt) {}
    public Stored find(int store,long id,boolean lock) {
        var records=jdbc.query("SELECT * FROM recommendation WHERE store_id=? AND recommendation_id=?"+(lock?" FOR UPDATE":""),this::row,store,id);
        if(records.isEmpty())throw new ApiException(404,"Recommendation not found");
        return withProducts(store,records).get(0);
    }
    /** Every stored recommendation of one snapshot, without JSON columns. */
    List<RecommendationGroups.Copy> copies(int store,int snapshot) {
        return jdbc.query("SELECT r.recommendation_id,r.identity_hash,r.type,r.canonical_key,r.anchor_product_id,r.utility,r.rule_version,r.policy_version,r.review_status,r.reviewed_at,h.history_id,a.recommendation_id AS analysed FROM recommendation r LEFT JOIN recommendation_analysis a ON a.recommendation_id=r.recommendation_id LEFT JOIN recommendation_review_history h ON h.store_id=r.store_id AND h.recommendation_id=r.recommendation_id AND h.resulting_version=r.version WHERE r.store_id=? AND r.utility_snapshot_id=?",(r,n)->{
            var reviewed=r.getTimestamp("reviewed_at");
            return new RecommendationGroups.Copy(r.getLong("recommendation_id"),r.getString("identity_hash"),RecType.valueOf(r.getString("type")),r.getString("canonical_key"),r.getObject("anchor_product_id",Integer.class),r.getBigDecimal("utility"),r.getString("rule_version"),r.getLong("policy_version"),ReviewStatus.valueOf(r.getString("review_status")),reviewed==null?null:reviewed.toInstant(),r.getObject("history_id",Long.class),r.getObject("analysed")!=null);
        },store,snapshot);
    }
    Set<Long> fromRun(int store,long run) {
        return new HashSet<>(jdbc.queryForList("SELECT DISTINCT recommendation_id FROM recommendation_source WHERE store_id=? AND run_id=?",Long.class,store,run));
    }
    record RunItem(long id,RecType type,String key,ReviewStatus status,String ruleVersion,long policyVersion) {}
    List<RunItem> runItems(int store,long run) {
        return jdbc.query("SELECT r.recommendation_id,r.type,r.canonical_key,r.review_status,r.rule_version,r.policy_version FROM recommendation r WHERE r.store_id=? AND r.recommendation_id IN (SELECT s.recommendation_id FROM recommendation_source s WHERE s.store_id=? AND s.run_id=?) ORDER BY r.recommendation_id",
            (r,n)->new RunItem(r.getLong(1),RecType.valueOf(r.getString(2)),r.getString(3),ReviewStatus.valueOf(r.getString(4)),r.getString(5),r.getLong(6)),store,store,run);
    }
    boolean runNeedsAnalysis(int store,long run) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM recommendation_source s LEFT JOIN recommendation_analysis a ON a.recommendation_id=s.recommendation_id WHERE s.store_id=? AND s.run_id=? AND a.recommendation_id IS NULL",Integer.class,store,run)>0;
    }
    /** For each given recommendation without analysis, the first run it came from. */
    List<Long> runsNeedingAnalysis(int store,List<Long> ids) {
        var runs=new TreeSet<Long>();
        for(var chunk:chunks(ids))runs.addAll(jdbc.queryForList("SELECT MIN(s.run_id) FROM recommendation_source s LEFT JOIN recommendation_analysis a ON a.recommendation_id=s.recommendation_id WHERE s.store_id=? AND a.recommendation_id IS NULL AND s.recommendation_id IN ("+placeholders(chunk.size())+") GROUP BY s.recommendation_id",Long.class,arguments(store,chunk)));
        return List.copyOf(runs);
    }
    record AnalysisRow(long recommendationId,String group,RecAnalysis analysis) {}
    /** The summary column stays empty: sentences are worded at every read, so a better wording also reaches older recommendations. */
    void saveAnalyses(int store,List<AnalysisRow> rows) {
        // Another reader may have stored the same derived values first; they are identical, so the first row stays.
        jdbc.batchUpdate("INSERT INTO recommendation_analysis(recommendation_id,store_id,group_hash,label,metrics,summary) VALUES (?,?,?,?,?,?) ON DUPLICATE KEY UPDATE recommendation_id=recommendation_analysis.recommendation_id",rows,RELATION_BATCH_SIZE,(ps,row)->{
            ps.setLong(1,row.recommendationId());ps.setInt(2,store);ps.setString(3,row.group());ps.setString(4,row.analysis().label().name());
            ps.setString(5,json.write(row.analysis().metrics()));ps.setString(6,"[]");
        });
    }
    /** Analyses of the given recommendations, and for each group with a review the copy whose review is the latest. */
    record Analyses(Map<Long,AnalysisRow> rows,Map<String,RecGroupDecision> decisions) {}
    Analyses analyses(int store,List<Long> ids) {
        var rows=new HashMap<Long,AnalysisRow>();var decisions=new HashMap<String,RecGroupDecision>();
        for(var chunk:chunks(ids)) {
            String in=placeholders(chunk.size());
            jdbc.query("SELECT recommendation_id,group_hash,label,metrics FROM recommendation_analysis WHERE store_id=? AND recommendation_id IN ("+in+")",
                (org.springframework.jdbc.core.RowCallbackHandler)r->rows.put(r.getLong(1),new AnalysisRow(r.getLong(1),r.getString(2),new RecAnalysis(RecLabel.valueOf(r.getString(3)),json.read(r.getString(4),RecMetrics.class),List.of(),null,List.of()))),arguments(store,chunk));
            // Ascending review order: the last row of a group wins.
            jdbc.query("SELECT a.group_hash,r.recommendation_id,r.review_status,r.reviewed_at FROM recommendation_analysis a JOIN recommendation r ON r.store_id=a.store_id AND r.recommendation_id=a.recommendation_id LEFT JOIN recommendation_review_history h ON h.store_id=r.store_id AND h.recommendation_id=r.recommendation_id AND h.resulting_version=r.version WHERE a.store_id=? AND r.reviewed_at IS NOT NULL AND a.group_hash IN (SELECT own.group_hash FROM recommendation_analysis own WHERE own.recommendation_id IN ("+in+")) ORDER BY r.reviewed_at,h.history_id,r.recommendation_id",
                (org.springframework.jdbc.core.RowCallbackHandler)r->decisions.put(r.getString(1),new RecGroupDecision(r.getLong(2),ReviewStatus.valueOf(r.getString(3)),r.getTimestamp(4).toInstant())),arguments(store,chunk));
        }
        return new Analyses(Map.copyOf(rows),Map.copyOf(decisions));
    }
    /** Frozen priority facts by snapshot, then product. The two queries do not depend on the number of recommendations. */
    Map<Integer,Map<Integer,RecProductPriority>> priorities(int store,List<Stored> records) {
        var result=new HashMap<Integer,Map<Integer,RecProductPriority>>();if(records.isEmpty())return result;
        var settings=new HashMap<Integer,FrozenSettings>();var names=new TreeMap<Integer,String>();var rows=new ArrayList<Map.Entry<Integer,RecommendationExplanation.FrozenRow>>();
        var snapshots=records.stream().map(Stored::snapshot).distinct().toList();
        for(var chunk:chunks(snapshots))jdbc.query("SELECT snapshot_id,config_snapshot FROM utility_snapshot WHERE store_id=? AND snapshot_id IN ("+placeholders(chunk.size())+")",
            (org.springframework.jdbc.core.RowCallbackHandler)r->settings.put(r.getInt(1),frozenSettings(r.getString(2))),arguments(store,chunk));
        for(var some:chunks(snapshots))for(var chunk:chunks(records.stream().flatMap(r->r.products().stream()).distinct().toList())) {
            var arguments=new ArrayList<Object>(some);arguments.add(store);arguments.addAll(chunk);
            jdbc.query("SELECT DISTINCT m.snapshot_id,p.product_id,p.name,m.weight_value,m.expiry_risk,m.season_weight,m.season_id,m.priority_source,m.priority_value FROM product p LEFT JOIN utility_matrix_item m ON m.product_id=p.product_id AND m.snapshot_id IN ("+placeholders(some.size())+") WHERE p.store_id=? AND p.product_id IN ("+placeholders(chunk.size())+")",
                (org.springframework.jdbc.core.RowCallbackHandler)r->{
                    int product=r.getInt(2);names.put(product,r.getString(3));var snapshot=r.getObject(1,Integer.class);if(snapshot==null)return;
                    rows.add(Map.entry(snapshot,new RecommendationExplanation.FrozenRow(product,r.getString(3),r.getBigDecimal(4),r.getBigDecimal(5),r.getBigDecimal(6),r.getObject(7,Integer.class),r.getString(8)==null?null:PrioritySource.valueOf(r.getString(8)),r.getBigDecimal(9))));
                },arguments.toArray());
        }
        for(int snapshot:snapshots) {
            var products=new HashMap<Integer,RecProductPriority>();result.put(snapshot,products);
            names.forEach((id,name)->products.put(id,RecommendationExplanation.product(new RecommendationExplanation.FrozenRow(id,name,null,null,null,null,null,null),null)));
        }
        for(var row:rows)result.get(row.getKey()).put(row.getValue().productId(),RecommendationExplanation.product(row.getValue(),settings.get(row.getKey())));
        return result;
    }
    /** Unreadable settings only mean that a reason is not available; they never block the recommendation. */
    private FrozenSettings frozenSettings(String stored) {
        try {return json.read(stored,FrozenSettings.class);}catch(RuntimeException ex){return null;}
    }
    /** Exact comparison of a pair with chance from the frozen baskets: below 0, 0 or above 0. Null when the snapshot has no rows. */
    Integer pairRelation(int snapshot,int total,RecPairLift pair) {
        var counts=jdbc.queryForList("SELECT COUNT(DISTINCT transaction_id) FROM utility_matrix_item WHERE snapshot_id=? AND product_id IN (?,?) GROUP BY product_id",Integer.class,snapshot,pair.productA(),pair.productB());
        return counts.size()!=2?null:Long.compare((long)pair.togetherCount()*total,(long)counts.get(0)*counts.get(1));
    }
    boolean anyFromRun(int store,long run) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM recommendation_source WHERE store_id=? AND run_id=?",Integer.class,store,run)>0;
    }
    private Stored row(ResultSet r,int n)throws SQLException {
        long id=r.getLong("recommendation_id");int store=r.getInt("store_id");var reviewed=r.getTimestamp("reviewed_at");
        return new Stored(id,store,r.getInt("utility_snapshot_id"),r.getString("canonical_key"),RecType.valueOf(r.getString("type")),List.of(),r.getObject("anchor_product_id",Integer.class),r.getBigDecimal("utility"),ReviewStatus.valueOf(r.getString("review_status")),r.getLong("version"),json.read(r.getString("policy_snapshot"),RecPolicy.class),json.read(r.getString("evidence"),TransactionEvidence.Evidence.class),json.read(r.getString("generation_eligibility"),EligibilityEvidence.class),List.of(json.read(r.getString("explanation"),String[].class)),r.getObject("reviewed_by",Integer.class),reviewed==null?null:reviewed.toInstant(),r.getString("review_reason"),r.getTimestamp("created_at").toInstant());
    }
    public long create(int store,int actor,int snapshot,String identity,String key,RecommendationRules.Candidate candidate,RecPolicy policy,RecommendationVersionedContracts.EligibilityV2 eligibility) {
        long id=insert("INSERT INTO recommendation(store_id,utility_snapshot_id,identity_hash,canonical_key,type,anchor_product_id,utility,support_count,rule_version,policy_version,policy_snapshot,evidence,generation_eligibility,explanation,created_by) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)","recommendation_id",store,snapshot,identity,key,candidate.type().name(),candidate.anchor(),candidate.utility(),candidate.evidence().supportCount(),policy.ruleVersion(),policy.version(),json.write(policy),json.write(candidate.evidence()),json.write(eligibility),json.write(candidate.explanation()),actor);
        for(int product:candidate.productIds())jdbc.update("INSERT INTO recommendation_item(recommendation_id,store_id,product_id) VALUES (?,?,?)",id,store,product);
        return id;
    }
    public void source(int store,long id,RecSource source) {
        int existing=jdbc.queryForObject("SELECT COUNT(*) FROM recommendation_source WHERE recommendation_id=? AND run_id=? AND pattern_id=?",Integer.class,id,source.runId(),source.patternId());
        if(existing==0)jdbc.update("INSERT INTO recommendation_source(store_id,recommendation_id,run_id,pattern_id,provenance) VALUES (?,?,?,?,?)",store,id,source.runId(),source.patternId(),json.write(source));
    }
    /** Seasons frozen in a recommendation's snapshot that have ended (end_date before today). */
    public List<EndedSeason> endedSeasons(int store,int snapshot,java.time.LocalDate today) {
        return jdbc.query("SELECT season_id,name,end_date FROM utility_snapshot_season WHERE store_id=? AND snapshot_id=? AND end_date<? ORDER BY season_id",
            (r,n)->new EndedSeason(r.getInt(1),r.getString(2),r.getObject(3,java.time.LocalDate.class)),store,snapshot,today);
    }
    public List<RecSource> sources(int store,long id){return jdbc.query("SELECT provenance FROM recommendation_source WHERE store_id=? AND recommendation_id=? ORDER BY run_id,pattern_id",(r,n)->json.read(r.getString(1),RecSource.class),store,id);}
    public List<RecReview> history(int store,long id){return jdbc.query("SELECT * FROM recommendation_review_history WHERE store_id=? AND recommendation_id=? ORDER BY resulting_version",(r,n)->new RecReview(ReviewStatus.valueOf(r.getString("old_status")),ReviewStatus.valueOf(r.getString("new_status")),r.getInt("reviewed_by"),r.getTimestamp("reviewed_at").toInstant(),r.getString("reason"),r.getLong("resulting_version"),json.read(r.getString("eligibility_check"),EligibilityEvidence.class)),store,id);}
    private record Filter(String sql,List<Object> args) {}
    private Filter filter(int store,Long run,Integer snapshot,RecType type,ReviewStatus status) {
        StringBuilder where=new StringBuilder(" WHERE r.store_id=?");var args=new ArrayList<Object>();args.add(store);
        if(run!=null){where.append(" AND EXISTS(SELECT 1 FROM recommendation_source s WHERE s.recommendation_id=r.recommendation_id AND s.store_id=r.store_id AND s.run_id=?)");args.add(run);}
        if(snapshot!=null){where.append(" AND r.utility_snapshot_id=?");args.add(snapshot);}
        if(type!=null){where.append(" AND r.type=?");args.add(type.name());}
        if(status!=null){where.append(" AND r.review_status=?");args.add(status.name());}
        return new Filter(where.toString(),args);
    }
    public long count(int store,Long run,Integer snapshot,RecType type,ReviewStatus status) {
        var f=filter(store,run,snapshot,type,status);
        return jdbc.queryForObject("SELECT COUNT(*) FROM recommendation r"+f.sql(),Long.class,f.args().toArray());
    }
    List<Long> ids(int store,Integer snapshot,RecType type,ReviewStatus status,int limit,long offset) {
        var f=filter(store,null,snapshot,type,status);f.args().add(limit);f.args().add(offset);
        return jdbc.queryForList("SELECT r.recommendation_id FROM recommendation r"+f.sql()+" ORDER BY r.recommendation_id DESC LIMIT ? OFFSET ?",Long.class,f.args().toArray());
    }
    public List<Stored> list(int store,Long run,Integer snapshot,RecType type,ReviewStatus status,int limit,long offset) {
        var f=filter(store,run,snapshot,type,status);f.args().add(limit);f.args().add(offset);
        return withProducts(store,jdbc.query("SELECT r.* FROM recommendation r"+f.sql()+" ORDER BY r.recommendation_id DESC LIMIT ? OFFSET ?",this::row,f.args().toArray()));
    }
    private List<Stored> withProducts(int store,List<Stored> records) {
        if(records.isEmpty())return List.of();
        var products=new HashMap<Long,List<Integer>>();
        for(var chunk:chunks(records.stream().map(Stored::id).toList())) {
            jdbc.query("SELECT recommendation_id,product_id FROM recommendation_item WHERE store_id=? AND recommendation_id IN ("+placeholders(chunk.size())+") ORDER BY recommendation_id,product_id",
                (org.springframework.jdbc.core.RowCallbackHandler)r->products.computeIfAbsent(r.getLong(1),ignored->new ArrayList<>()).add(r.getInt(2)),arguments(store,chunk));
        }
        return records.stream().map(r->new Stored(r.id(),r.store(),r.snapshot(),r.key(),r.type(),List.copyOf(products.getOrDefault(r.id(),List.of())),r.anchor(),r.utility(),r.status(),r.version(),r.policy(),r.evidence(),r.eligibility(),r.explanation(),r.reviewer(),r.reviewedAt(),r.reason(),r.createdAt())).toList();
    }
    /** Related audit data is loaded in bounded, Store-scoped chunks rather than once per candidate. */
    public record Relations(Map<Long,List<RecSource>> sources,Map<Long,List<RecReview>> history) {}
    public Relations relations(int store,List<Long> ids) {
        var sources=new HashMap<Long,List<RecSource>>();var history=new HashMap<Long,List<RecReview>>();
        for(var chunk:chunks(ids)) {
            String selected=" WHERE store_id=? AND recommendation_id IN ("+placeholders(chunk.size())+")";
            jdbc.query("SELECT recommendation_id,provenance FROM recommendation_source"+selected+" ORDER BY recommendation_id,run_id,pattern_id",
                (org.springframework.jdbc.core.RowCallbackHandler)r->sources.computeIfAbsent(r.getLong(1),ignored->new ArrayList<>()).add(json.read(r.getString(2),RecSource.class)),arguments(store,chunk));
            jdbc.query("SELECT * FROM recommendation_review_history"+selected+" ORDER BY recommendation_id,resulting_version",
                (org.springframework.jdbc.core.RowCallbackHandler)r->history.computeIfAbsent(r.getLong("recommendation_id"),ignored->new ArrayList<>()).add(historyRow(r)),arguments(store,chunk));
        }
        sources.replaceAll((id,values)->List.copyOf(values));history.replaceAll((id,values)->List.copyOf(values));
        return new Relations(Map.copyOf(sources),Map.copyOf(history));
    }
    private RecReview historyRow(ResultSet r)throws SQLException {return new RecReview(ReviewStatus.valueOf(r.getString("old_status")),ReviewStatus.valueOf(r.getString("new_status")),r.getInt("reviewed_by"),r.getTimestamp("reviewed_at").toInstant(),r.getString("reason"),r.getLong("resulting_version"),json.read(r.getString("eligibility_check"),EligibilityEvidence.class));}
    private static <T> List<List<T>> chunks(List<T> ids) {
        var result=new ArrayList<List<T>>();for(int start=0;start<ids.size();start+=RELATION_BATCH_SIZE)result.add(ids.subList(start,Math.min(start+RELATION_BATCH_SIZE,ids.size())));return result;
    }
    private static String placeholders(int size){return String.join(",",Collections.nCopies(size,"?"));}
    private static Object[] arguments(int store,List<?> ids){var args=new ArrayList<Object>();args.add(store);args.addAll(ids);return args.toArray();}
    public void review(Stored rec,int actor,String reason,ReviewStatus next,RecommendationVersionedContracts.EligibilityV2 eligibility) {
        int changed=jdbc.update("UPDATE recommendation SET review_status=?,version=version+1,reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP,review_reason=? WHERE store_id=? AND recommendation_id=? AND version=? AND review_status='PENDING_REVIEW'",next.name(),actor,reason,rec.store(),rec.id(),rec.version());
        if(changed!=1)throw new ApiException(409,"Recommendation review version or state changed");
        jdbc.update("INSERT INTO recommendation_review_history(store_id,recommendation_id,old_status,new_status,reviewed_by,reason,resulting_version,eligibility_check) VALUES (?,?,'PENDING_REVIEW',?,?,?,?,?)",rec.store(),rec.id(),next.name(),actor,reason,rec.version()+1,json.write(eligibility));
    }
    private long insert(String sql,String key,Object...args){var holder=new GeneratedKeyHolder();jdbc.update(c->{var ps=c.prepareStatement(sql,new String[]{key});for(int i=0;i<args.length;i++)ps.setObject(i+1,args[i]);return ps;},holder);return Objects.requireNonNull(holder.getKey()).longValue();}
}
