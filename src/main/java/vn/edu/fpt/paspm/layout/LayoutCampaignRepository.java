package vn.edu.fpt.paspm.layout;

import vn.edu.fpt.paspm.notification.Inbox;
import static vn.edu.fpt.paspm.notification.Notice.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import vn.edu.fpt.paspm.common.ApiException;
import static vn.edu.fpt.paspm.layout.LayoutContracts.*;

@Repository
public class LayoutCampaignRepository {
    private static final String REJECTION_ACTION = "CAMPAIGN_REJECTION";
    private static final int REJECTION_HISTORY_VERSION = 1;

    private record RejectionEvidence(String action, int schemaVersion, long campaignVersion,
            long layoutId, long layoutVersion, String actorRole, String feedback) {}
    private final Inbox inbox;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public LayoutCampaignRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc; this.inbox = new Inbox(jdbc);
        this.json = json;
    }

    public record CampaignRow(long id, int storeId, Integer snapshotId, Long sourceMiningRunId, String name, CampaignStatus status,
            long version, Long layoutAId, Long layoutBId, Long selectedLayoutId,
            CampaignDecision decision, Long decisionReportId, Instant createdAt, Instant publishedAt,
            Instant activatedAt, Instant endedAt, CampaignSource source,
            PrioritySectionRanking.Mode priorityMode, LocalDate priorityReferenceDate,
            boolean personalisation, boolean buyAgain) {}

    public record LayoutRow(long id, int storeId, long campaignId, Integer snapshotId, LayoutRole role,
            LayoutStatus status, long version, String name, String baselineParams, Instant createdAt, Instant updatedAt) {}

    public record PlacementRow(Integer productId, Long recommendationId, String type, String sku,
            String productName, String zone, int blockNo, int position, long placementId) {}

    public record SnapshotProductRow(int productId, String sku, String productName, String productStatus,
            boolean deleted, BigDecimal snapshotWeightedUtility) {}

    public record ReportRow(long reportId, long campaignId, int snapshotId, Long sourceMiningRunId, LocalDate rangeStart,
            LocalDate rangeEnd, int createdBy, String sourceNamespace, String datasetHash, int evaluationCount,
            boolean simulated, String algorithmVersion, String assumptions, Instant createdAt) {}

    public record ReportLayoutRow(long layoutId, long layoutVersion, LayoutRole role,
            int hitCount, int hitDenominator, int bundleCount, int bundleDenominator,
            BigDecimal utilityNumerator, BigDecimal utilityDenominator,
            BigDecimal priorityCoverage, Integer priorityCoverageDenominator) {}

    public record AnalysisRow(long runId, long requestId, int snapshotId, String runStatus, String snapshotStatus,
            String minUtilMode, BigDecimal minUtilValue, Instant completedAt, LocalDate rangeStart, LocalDate rangeEnd) {}

    private static final String ANALYSIS_SELECT = "SELECT r.run_id,r.request_id,q.utility_snapshot_id,r.status AS run_status,"
            + "s.status AS snapshot_status,q.min_util_mode,q.min_util_value,r.completed_at,s.range_start,s.range_end "
            + "FROM mining_run r JOIN mining_request q ON q.store_id=r.store_id AND q.request_id=r.request_id "
            + "JOIN utility_snapshot s ON s.store_id=q.store_id AND s.snapshot_id=q.utility_snapshot_id";
    private static final RowMapper<AnalysisRow> ANALYSIS = (rs, row) -> new AnalysisRow(rs.getLong("run_id"),
            rs.getLong("request_id"), rs.getInt("utility_snapshot_id"), rs.getString("run_status"),
            rs.getString("snapshot_status"), rs.getString("min_util_mode"), rs.getBigDecimal("min_util_value"),
            instant(rs, "completed_at"), rs.getDate("range_start").toLocalDate(), rs.getDate("range_end").toLocalDate());
    private static final RowMapper<CampaignRow> CAMPAIGN = (rs, row) -> campaign(rs);
    private static final RowMapper<LayoutRow> LAYOUT = (rs, row) -> layout(rs);
    private static final RowMapper<ReportRow> REPORT = (rs, row) -> report(rs);

    public void lockStore(int storeId) {
        List<Integer> rows = jdbc.query("SELECT store_id FROM store WHERE store_id=? FOR UPDATE",
                (rs, row) -> rs.getInt(1), storeId);
        if (rows.isEmpty()) throw new ApiException(404, "Store not found");
    }

    public long createCampaign(int storeId, int snapshotId, long sourceMiningRunId, String name, int actorId) {
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO campaign(store_id,utility_snapshot_id,source_mining_run_id,name,created_by)
                    VALUES (?,?,?,?,?)
                    """, new String[] {"campaign_id"});
            statement.setInt(1, storeId);
            statement.setInt(2, snapshotId);
            statement.setLong(3, sourceMiningRunId);
            statement.setString(4, name);
            statement.setInt(5, actorId);
            return statement;
        }, key);
        return requiredKey(key.getKey(), "campaign_id");
    }

    public long createPriorityCampaign(int storeId, Integer snapshotId, Long miningRunId,
            CreatePriorityCampaignRequest request, LocalDate date, int actorId) {
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO campaign(store_id,utility_snapshot_id,source_mining_run_id,name,created_by,
                                         campaign_source,priority_mode,priority_reference_date)
                    VALUES (?,?,?,?,?,?,?,?)
                    """, new String[] {"campaign_id"});
            statement.setInt(1, storeId);
            statement.setObject(2, snapshotId);
            statement.setObject(3, miningRunId);
            statement.setString(4, request.name());
            statement.setInt(5, actorId);
            statement.setString(6, request.source().name());
            statement.setString(7, request.priorityMode().name());
            statement.setObject(8, date);
            return statement;
        }, key);
        return requiredKey(key.getKey(), "campaign_id");
    }

    public CampaignRow campaign(int storeId, long campaignId, boolean lock) {
        var rows = jdbc.query("SELECT * FROM campaign WHERE store_id=? AND campaign_id=?"
                + (lock ? " FOR UPDATE" : ""), CAMPAIGN, storeId, campaignId);
        if (rows.isEmpty()) throw new ApiException(404, "Campaign not found");
        return rows.get(0);
    }

    /** Analysis (mining run) facts, or {@code null} when the run does not exist in this Store. */
    public AnalysisRow analysis(int storeId, long runId) {
        var rows = jdbc.query(ANALYSIS_SELECT + " WHERE r.store_id=? AND r.run_id=?", ANALYSIS, storeId, runId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** COMPLETED runs of the Store whose Snapshot is READY, newest run first. */
    public List<AnalysisRow> completedAnalyses(int storeId, int page, int pageSize) {
        return jdbc.query(ANALYSIS_SELECT + " WHERE r.store_id=? AND r.status='COMPLETED' AND s.status='READY' "
                + "ORDER BY r.run_id DESC LIMIT ? OFFSET ?", ANALYSIS, storeId, pageSize, (long) page * pageSize);
    }

    public long countCompletedAnalyses(int storeId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM mining_run r JOIN mining_request q ON q.store_id=r.store_id AND q.request_id=r.request_id "
                + "JOIN utility_snapshot s ON s.store_id=q.store_id AND s.snapshot_id=q.utility_snapshot_id "
                + "WHERE r.store_id=? AND r.status='COMPLETED' AND s.status='READY'", Long.class, storeId);
    }

    public int approvedRecommendationCount(int storeId, long runId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM recommendation rec WHERE rec.store_id=? AND rec.review_status='APPROVED' "
                + "AND EXISTS (SELECT 1 FROM recommendation_source rs WHERE rs.store_id=rec.store_id "
                + "AND rs.recommendation_id=rec.recommendation_id AND rs.run_id=?)", Integer.class, storeId, runId);
    }

    /** APPROVED recommendation ids of the Store, optionally restricted to one Snapshot and/or one source run. */
    public List<Long> approvedRecommendationIds(int storeId, Integer snapshotId, Long runId) {
        var sql = new StringBuilder("SELECT rec.recommendation_id FROM recommendation rec WHERE rec.store_id=? AND rec.review_status='APPROVED'");
        var args = new ArrayList<Object>(List.of(storeId));
        if (snapshotId != null) { sql.append(" AND rec.utility_snapshot_id=?"); args.add(snapshotId); }
        if (runId != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM recommendation_source rs WHERE rs.store_id=rec.store_id "
                    + "AND rs.recommendation_id=rec.recommendation_id AND rs.run_id=?)");
            args.add(runId);
        }
        return jdbc.query(sql.append(" ORDER BY rec.recommendation_id").toString(), (rs, row) -> rs.getLong(1), args.toArray());
    }

    /** The subset of {@code recommendationIds} that has a recommendation_source row for {@code runId}. */
    public Set<Long> recommendationIdsSourcedByRun(int storeId, long runId, Collection<Long> recommendationIds) {
        if (recommendationIds.isEmpty()) return Set.of();
        String placeholders = String.join(",", java.util.Collections.nCopies(recommendationIds.size(), "?"));
        var args = new ArrayList<Object>(List.of(storeId, runId));
        args.addAll(recommendationIds);
        return new java.util.HashSet<>(jdbc.query("SELECT DISTINCT recommendation_id FROM recommendation_source "
                + "WHERE store_id=? AND run_id=? AND recommendation_id IN (" + placeholders + ")",
                (rs, row) -> rs.getLong(1), args.toArray()));
    }

    /** The immutable source run of a campaign; {@code null} for a legacy campaign. */
    public Long campaignSourceRun(int storeId, long campaignId) {
        var rows = jdbc.query("SELECT source_mining_run_id FROM campaign WHERE store_id=? AND campaign_id=?",
                (rs, row) -> nullableLong(rs, "source_mining_run_id"), storeId, campaignId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public CampaignRow activeCampaign(int storeId, boolean lock) {
        var rows = jdbc.query("SELECT * FROM campaign WHERE store_id=? AND status='ACTIVE' ORDER BY campaign_id"
                + (lock ? " FOR UPDATE" : ""), CAMPAIGN, storeId);
        if (rows.size() > 1) throw new IllegalStateException("Multiple active campaigns violate the Store invariant");
        return rows.isEmpty() ? null : rows.get(0);
    }

    public long insertLayout(int storeId, long campaignId, Integer snapshotId, LayoutRole role,
            LayoutStatus status, String name, String baselineParams, int actorId) {
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO storefront_layout(store_id,campaign_id,utility_snapshot_id,role,status,name,baseline_params,created_by)
                    VALUES (?,?,?,?,?,?,?,?)
                    """, new String[] {"layout_id"});
            statement.setInt(1, storeId);
            statement.setLong(2, campaignId);
            statement.setObject(3, snapshotId);
            statement.setString(4, role.name());
            statement.setString(5, status.name());
            statement.setString(6, name);
            statement.setString(7, baselineParams);
            statement.setInt(8, actorId);
            return statement;
        }, key);
        return requiredKey(key.getKey(), "layout_id");
    }

    public void setCampaignLayouts(int storeId, long campaignId, long layoutAId, Long layoutBId) {
        int changed = jdbc.update("""
                UPDATE campaign SET layout_a_id=?,layout_b_id=?
                WHERE store_id=? AND campaign_id=? AND layout_a_id IS NULL AND layout_b_id IS NULL
                """, layoutAId, layoutBId, storeId, campaignId);
        if (changed != 1) throw new IllegalStateException("Campaign layouts were not initialized exactly once");
    }

    public LayoutRow layout(int storeId, long layoutId, boolean lock) {
        var rows = jdbc.query("SELECT * FROM storefront_layout WHERE store_id=? AND layout_id=?"
                + (lock ? " FOR UPDATE" : ""), LAYOUT, storeId, layoutId);
        if (rows.isEmpty()) throw new ApiException(404, "Layout not found");
        return rows.get(0);
    }

    public List<LayoutRow> layouts(int storeId, Long campaignId, int page, int pageSize) {
        String filter = campaignId == null ? "" : " AND campaign_id=?";
        Object[] args = campaignId == null
                ? new Object[] {storeId, pageSize, (long) page * pageSize}
                : new Object[] {storeId, campaignId, pageSize, (long) page * pageSize};
        return jdbc.query("SELECT * FROM storefront_layout WHERE store_id=?" + filter
                + " ORDER BY updated_at DESC,layout_id DESC LIMIT ? OFFSET ?", LAYOUT, args);
    }

    public long countLayouts(int storeId, Long campaignId) {
        if (campaignId == null) return jdbc.queryForObject(
                "SELECT COUNT(*) FROM storefront_layout WHERE store_id=?", Long.class, storeId);
        return jdbc.queryForObject("SELECT COUNT(*) FROM storefront_layout WHERE store_id=? AND campaign_id=?",
                Long.class, storeId, campaignId);
    }

    public List<PlacementRow> placements(int storeId, long layoutId) {
        return jdbc.query("""
                SELECT p.placement_id,p.product_id,p.recommendation_id,r.type,p.zone,p.block_no,p.position,
                       c.sku,c.name AS product_name
                FROM layout_placement p
                JOIN product c ON c.store_id=p.store_id AND c.product_id=p.product_id
                LEFT JOIN recommendation r ON r.store_id=p.store_id AND r.recommendation_id=p.recommendation_id
                WHERE p.store_id=? AND p.layout_id=?
                ORDER BY p.zone,p.block_no,p.position,p.product_id
                """, (rs, row) -> new PlacementRow(rs.getInt("product_id"),
                nullableLong(rs, "recommendation_id"), rs.getString("type"), rs.getString("sku"),
                rs.getString("product_name"), rs.getString("zone"), rs.getInt("block_no"),
                rs.getInt("position"), rs.getLong("placement_id")), storeId, layoutId);
    }

    public List<SnapshotProductRow> snapshotProducts(int storeId, int snapshotId, String query,
            int page, int pageSize) {
        String filter = query.isBlank() ? "" : " AND (LOWER(p.name) LIKE LOWER(?) OR LOWER(p.sku) LIKE LOWER(?))";
        String term = "%" + query.trim() + "%";
        Object[] args = query.isBlank()
                ? new Object[] {storeId, snapshotId, pageSize, (long) page * pageSize}
                : new Object[] {storeId, snapshotId, term, term, pageSize, (long) page * pageSize};
        return jdbc.query("""
                SELECT p.product_id,p.sku,p.name,p.status,p.deleted_at,
                       SUM(m.weighted_utility) AS snapshot_weighted_utility
                FROM utility_matrix_item m
                JOIN utility_snapshot s ON s.snapshot_id=m.snapshot_id AND s.store_id=?
                JOIN product p ON p.product_id=m.product_id AND p.store_id=s.store_id
                WHERE m.snapshot_id=?
                """.replace("WHERE m.snapshot_id=?", "WHERE m.snapshot_id=?" + filter)
                + """
                GROUP BY p.product_id,p.sku,p.name,p.status,p.deleted_at
                ORDER BY p.name,p.product_id LIMIT ? OFFSET ?
                """, (rs, row) -> new SnapshotProductRow(rs.getInt("product_id"), rs.getString("sku"),
                rs.getString("name"), rs.getString("status"), rs.getTimestamp("deleted_at") != null,
                rs.getBigDecimal("snapshot_weighted_utility")), args);
    }

    public long countSnapshotProducts(int storeId, int snapshotId, String query) {
        String filter = query.isBlank() ? "" : " AND (LOWER(p.name) LIKE LOWER(?) OR LOWER(p.sku) LIKE LOWER(?))";
        String term = "%" + query.trim() + "%";
        if (query.isBlank()) return jdbc.queryForObject("""
                SELECT COUNT(DISTINCT m.product_id)
                FROM utility_matrix_item m
                JOIN utility_snapshot s ON s.snapshot_id=m.snapshot_id AND s.store_id=?
                WHERE m.snapshot_id=?
                """, Long.class, storeId, snapshotId);
        return jdbc.queryForObject("""
                SELECT COUNT(DISTINCT m.product_id)
                FROM utility_matrix_item m
                JOIN utility_snapshot s ON s.snapshot_id=m.snapshot_id AND s.store_id=?
                JOIN product p ON p.product_id=m.product_id AND p.store_id=s.store_id
                WHERE m.snapshot_id=?
                """ + filter, Long.class, storeId, snapshotId, term, term);
    }

    public void requireProductsInStore(int storeId, Collection<Integer> productIds) {
        if (productIds.isEmpty()) return;
        Set<Integer> ids = new TreeSet<>(productIds);
        String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        Object[] args = new Object[ids.size() + 1];
        args[0] = storeId;
        int index = 1;
        for (Integer id : ids) args[index++] = id;
        List<Integer> found = jdbc.queryForList(
                "SELECT product_id FROM product WHERE store_id=? AND product_id IN (" + placeholders + ")",
                Integer.class, args);
        if (found.size() != ids.size()) throw new ApiException(404, "Product not found");
    }

    public void replacePlacements(int storeId, long layoutId, int snapshotId, List<PlacementBlock> blocks) {
        jdbc.update("DELETE FROM layout_placement WHERE store_id=? AND layout_id=?", storeId, layoutId);
        var rows = new ArrayList<Object[]>();
        for (PlacementBlock block : blocks) {
            for (int i = 0; i < block.productIds().size(); i++) {
                rows.add(new Object[] {storeId, layoutId, snapshotId, block.recommendationId(),
                        block.productIds().get(i), block.zone(), block.blockNo(), block.startPosition() + i});
            }
        }
        if (!rows.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO layout_placement(store_id,layout_id,utility_snapshot_id,recommendation_id,
                        product_id,zone,block_no,position)
                    VALUES (?,?,?,?,?,?,?,?)
                    """, rows);
        }
    }

    public void replaceIndividualPlacements(int storeId, long layoutId, Integer snapshotId,
            List<PlacementRequest> placements, List<Long> placementIds) {
        jdbc.update("DELETE FROM layout_placement WHERE store_id=? AND layout_id=?", storeId, layoutId);
        var retained = new ArrayList<Object[]>();
        var added = new ArrayList<Object[]>();
        for (int i = 0; i < placements.size(); i++) {
            PlacementRequest placement = placements.get(i);
            Long id = placementIds.get(i);
            if (id == null) {
                added.add(new Object[] {storeId, layoutId, snapshotId, placement.sourceRecommendationId(),
                        placement.productId(), placement.zone(), placement.blockNo(), placement.position()});
            } else {
                retained.add(new Object[] {storeId, layoutId, snapshotId, placement.sourceRecommendationId(),
                        placement.productId(), placement.zone(), placement.blockNo(), placement.position(), id});
            }
        }
        if (!retained.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO layout_placement(store_id,layout_id,utility_snapshot_id,recommendation_id,
                        product_id,zone,block_no,position,placement_id)
                    VALUES (?,?,?,?,?,?,?,?,?)
                    """, retained);
        }
        if (!added.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO layout_placement(store_id,layout_id,utility_snapshot_id,recommendation_id,
                        product_id,zone,block_no,position)
                    VALUES (?,?,?,?,?,?,?,?)
                    """, added);
        }
    }

    public void insertBaselinePlacements(int storeId, long layoutId, int snapshotId, List<Integer> productIds) {
        var rows = new ArrayList<Object[]>();
        for (int i = 0; i < productIds.size(); i++) {
            int position = i + 1;
            rows.add(new Object[] {storeId, layoutId, snapshotId, productIds.get(i), "BASELINE", position, position});
        }
        if (!rows.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO layout_placement(store_id,layout_id,utility_snapshot_id,recommendation_id,
                        product_id,zone,block_no,position)
                    VALUES (?,?,?,NULL,?,?,?,?)
                    """, rows);
        }
    }

    public void saveRevision(int storeId, long layoutId, long version,
            List<PlacementRow> placements, int actorId, String contentHash) {
        saveRevision(storeId, layoutId, version, placements, actorId, contentHash, null);
    }

    public void saveRevision(int storeId, long layoutId, long version,
            List<PlacementRow> placements, int actorId, String contentHash,
            Map<Long, PriorityPlacementEvidence> priorityEvidence) {
        jdbc.update("""
                INSERT INTO storefront_layout_revision(store_id,layout_id,version,placements_json,
                    content_sha256,created_by,priority_evidence)
                VALUES (?,?,?,?,?,?,?)
                """, storeId, layoutId, version, writeJson(placements), contentHash, actorId,
                priorityEvidence == null ? null : writeJson(priorityEvidence));
    }

    Map<Long, PriorityPlacementEvidence> priorityEvidence(LayoutRow layout) {
        String payload = jdbc.query("""
                SELECT priority_evidence FROM storefront_layout_revision
                WHERE store_id=? AND layout_id=? AND version=?
                """, rs -> rs.next() ? rs.getString(1) : null, layout.storeId(), layout.id(), layout.version());
        if (payload == null) return Map.of();
        try {
            JsonNode node = json.readTree(payload);
            if (node.isTextual()) node = json.readTree(node.asText());
            return json.convertValue(node,
                    new com.fasterxml.jackson.core.type.TypeReference<Map<Long, PriorityPlacementEvidence>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not read frozen priority placement evidence", e);
        }
    }

    public boolean lockRevision(int storeId, long layoutId, long layoutVersion) {
        return jdbc.query("""
                SELECT 1 FROM storefront_layout_revision WHERE store_id=? AND layout_id=? AND version=? FOR UPDATE
                """, ResultSet::next, storeId, layoutId, layoutVersion);
    }

    public List<Integer> baselineProducts(int storeId, int snapshotId) {
        return jdbc.query("""
                SELECT m.product_id
                FROM utility_matrix_item m
                JOIN utility_snapshot s ON s.snapshot_id=m.snapshot_id AND s.store_id=?
                WHERE m.snapshot_id=?
                GROUP BY m.product_id
                ORDER BY COUNT(DISTINCT m.transaction_id) DESC,m.product_id ASC
                """, (rs, row) -> rs.getInt(1), storeId, snapshotId);
    }

    public Map<Integer, BigDecimal> weightedUtilityByProduct(int snapshotId) {
        var map = new LinkedHashMap<Integer, BigDecimal>();
        jdbc.query("""
                SELECT product_id,SUM(weighted_utility) AS utility
                FROM utility_matrix_item WHERE snapshot_id=? GROUP BY product_id
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs ->
                map.put(rs.getInt("product_id"), rs.getBigDecimal("utility")), snapshotId);
        return map;
    }

    public Map<Integer, Boolean> snapshotPriorityByProduct(int storeId, int snapshotId) {
        var priority = new LinkedHashMap<Integer, Boolean>();
        jdbc.query("""
                SELECT m.product_id, MIN(m.weight_value) AS lowest_weight, MAX(m.weight_value) AS highest_weight
                FROM utility_matrix_item m
                JOIN utility_snapshot s ON s.snapshot_id=m.snapshot_id
                WHERE s.store_id=? AND m.snapshot_id=?
                GROUP BY m.product_id
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
            BigDecimal lowest = rs.getBigDecimal("lowest_weight");
            BigDecimal highest = rs.getBigDecimal("highest_weight");
            if (lowest.compareTo(highest) == 0) {
                priority.put(rs.getInt("product_id"), lowest.compareTo(BigDecimal.ONE) > 0);
            }
        }, storeId, snapshotId);
        return priority;
    }

    public void updateLayoutState(int storeId, long layoutId, LayoutStatus status) {
        jdbc.update("UPDATE storefront_layout SET status=?,updated_at=CURRENT_TIMESTAMP WHERE store_id=? AND layout_id=?",
                status.name(), storeId, layoutId);
    }

    public void updateLayoutVersion(int storeId, long layoutId, long expectedVersion) {
        int changed = jdbc.update("""
                UPDATE storefront_layout SET version=version+1,updated_at=CURRENT_TIMESTAMP
                WHERE store_id=? AND layout_id=? AND version=?
                """, storeId, layoutId, expectedVersion);
        if (changed != 1) throw new ApiException(409, "Layout version is stale");
    }

    public void updateCampaignDecision(int storeId, long campaignId, long expectedVersion,
            CampaignDecision decision, Long selectedLayoutId, Long reportId) {
        int changed = jdbc.update("""
                UPDATE campaign SET decision=?,selected_layout_id=?,decision_report_id=?,version=version+1
                WHERE store_id=? AND campaign_id=? AND version=? AND status='DRAFT'
                """, decision.name(), selectedLayoutId, reportId, storeId, campaignId, expectedVersion);
        if (changed != 1) throw new ApiException(409, "Campaign state or version changed");
    }

    public void clearCampaignDecision(int storeId, long campaignId) {
        jdbc.update("""
                UPDATE campaign SET decision=NULL,selected_layout_id=NULL,decision_report_id=NULL,version=version+1
                WHERE store_id=? AND campaign_id=? AND status='DRAFT' AND decision IS NOT NULL
                """, storeId, campaignId);
    }

    public void returnPublishedToDraft(int storeId, long campaignId, long expectedVersion) {
        int changed = jdbc.update("""
                UPDATE campaign
                SET status='DRAFT',version=version+1,decision=NULL,selected_layout_id=NULL,decision_report_id=NULL
                WHERE store_id=? AND campaign_id=? AND version=? AND status='PUBLISHED'
                """, storeId, campaignId, expectedVersion);
        if (changed != 1) throw new ApiException(409, "Campaign state or version changed");
    }

    public void transitionCampaign(int storeId, long campaignId, long expectedVersion,
            CampaignStatus from, CampaignStatus to, int actorId) {
        String auditColumns = switch (to) {
            case PUBLISHED -> ",published_by=?,published_at=CURRENT_TIMESTAMP";
            case ACTIVE -> ",activated_by=?,activated_at=CURRENT_TIMESTAMP,ended_by=NULL,ended_at=NULL";
            case ENDED -> ",ended_by=?,ended_at=CURRENT_TIMESTAMP";
            case DRAFT -> "";
        };
        Object[] args = auditColumns.isEmpty()
                ? new Object[] {to.name(), storeId, campaignId, expectedVersion, from.name()}
                : new Object[] {to.name(), actorId, storeId, campaignId, expectedVersion, from.name()};
        int changed = jdbc.update("UPDATE campaign SET status=?,version=version+1" + auditColumns
                + " WHERE store_id=? AND campaign_id=? AND version=? AND status=?", args);
        if (changed != 1) throw new ApiException(409, "Campaign state or version changed");
        if (to == CampaignStatus.ACTIVE)
            inbox.send(CAMPAIGN_ACTIVATED,storeId,null,campaignId,campaignId+":"+expectedVersion,
                    CAMPAIGN_ACTIVATED.message(campaignId));
    }

    public void history(int storeId, long campaignId, String oldStatus, CampaignStatus newStatus,
            int actorId, Long previousActiveId, Object validation) {
        jdbc.update("""
                INSERT INTO campaign_history(store_id,campaign_id,old_status,new_status,actor_id,
                    previous_active_campaign_id,validation_result)
                VALUES (?,?,?,?,?,?,?)
                """, storeId, campaignId, oldStatus, newStatus.name(), actorId, previousActiveId,
                validation == null ? null : writeJson(validation));
    }

    public void recordRejection(int storeId, CampaignRow campaign, LayoutRow selected, int actorId, String feedback) {
        var evidence = new RejectionEvidence(REJECTION_ACTION, REJECTION_HISTORY_VERSION, campaign.version(),
                selected.id(), selected.version(), "STORE_ADMIN", feedback);
        history(storeId, campaign.id(), CampaignStatus.PUBLISHED.name(), CampaignStatus.DRAFT, actorId, null, evidence);
    }

    public List<CampaignRejectionView> rejections(int storeId, long campaignId) {
        return jdbc.query("""
                SELECT history_id,campaign_id,old_status,new_status,actor_id,occurred_at,validation_result
                FROM campaign_history
                WHERE store_id=? AND campaign_id=? AND old_status='PUBLISHED' AND new_status='DRAFT'
                    AND validation_result IS NOT NULL
                ORDER BY occurred_at DESC,history_id DESC
                """, rs -> {
            List<CampaignRejectionView> result = new ArrayList<>();
            while (rs.next()) {
                RejectionEvidence evidence = readRejectionEvidence(rs.getString("validation_result"));
                if (evidence != null) {
                    result.add(rejectionView(rs, evidence));
                }
            }
            return result;
        }, storeId, campaignId);
    }

    Map<Long, CampaignRejectionView> unresolvedRejections(int storeId, List<CampaignRow> campaigns) {
        List<Long> drafts = campaigns.stream()
                .filter(campaign -> campaign.status() == CampaignStatus.DRAFT)
                .map(CampaignRow::id).toList();
        if (drafts.isEmpty()) return Map.of();

        // Inspect the last return to draft, including ordinary withdrawal. A publish
        // resolves the prior rejection even if the campaign is later withdrawn.
        String placeholders = String.join(",", java.util.Collections.nCopies(drafts.size(), "?"));
        List<Object> arguments = new ArrayList<>();
        arguments.add(storeId);
        arguments.addAll(drafts);
        return jdbc.query("""
                SELECT history_id,campaign_id,old_status,new_status,actor_id,occurred_at,validation_result
                FROM (
                    SELECT h.*, ROW_NUMBER() OVER (PARTITION BY campaign_id ORDER BY history_id DESC) AS row_no
                    FROM campaign_history h
                    WHERE store_id=? AND old_status='PUBLISHED' AND new_status='DRAFT'
                        AND campaign_id IN (%s)
                ) transitions
                WHERE row_no=1
                """.formatted(placeholders), rs -> {
            Map<Long, CampaignRejectionView> result = new LinkedHashMap<>();
            while (rs.next()) {
                String payload = rs.getString("validation_result");
                RejectionEvidence evidence = payload == null ? null : readRejectionEvidence(payload);
                if (evidence != null) result.put(rs.getLong("campaign_id"), rejectionView(rs, evidence));
            }
            return result;
        }, arguments.toArray());
    }

    private static CampaignRejectionView rejectionView(ResultSet rs, RejectionEvidence evidence) throws SQLException {
        return new CampaignRejectionView(rs.getLong("history_id"), rs.getLong("campaign_id"),
                evidence.campaignVersion(), evidence.layoutId(), evidence.layoutVersion(),
                rs.getInt("actor_id"), evidence.actorRole(), evidence.feedback(),
                CampaignStatus.valueOf(rs.getString("old_status")),
                CampaignStatus.valueOf(rs.getString("new_status")), instant(rs, "occurred_at"));
    }

    private RejectionEvidence readRejectionEvidence(String payload) {
        try {
            JsonNode evidence = json.readTree(payload);
            // MySQL binds a JSON object, while H2 stores the bound value as a JSON string.
            if (evidence.isTextual()) evidence = json.readTree(evidence.asText());
            if (!REJECTION_ACTION.equals(evidence.path("action").asText())) return null;
            if (evidence.path("schemaVersion").asInt() != REJECTION_HISTORY_VERSION) {
                throw new IllegalStateException("Unsupported campaign rejection history version");
            }
            return json.treeToValue(evidence, RejectionEvidence.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not read campaign rejection evidence", e);
        }
    }

    public Long previousActiveCampaign(int storeId, long campaignId) {
        return jdbc.query("""
                SELECT previous_active_campaign_id FROM campaign_history
                WHERE store_id=? AND campaign_id=? AND new_status='ACTIVE'
                ORDER BY occurred_at DESC,history_id DESC LIMIT 1
                """, rs -> rs.next() ? nullableLong(rs, 1) : null, storeId, campaignId);
    }

    public long countCampaigns(int storeId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM campaign WHERE store_id=?", Long.class, storeId);
    }

    public List<CampaignRow> campaigns(int storeId, int page, int pageSize) {
        return jdbc.query("""
                SELECT * FROM campaign WHERE store_id=?
                ORDER BY created_at DESC,campaign_id DESC LIMIT ? OFFSET ?
                """, CAMPAIGN, storeId, pageSize, (long) page * pageSize);
    }

    public List<Long> campaignReportIds(int storeId, long campaignId) {
        return jdbc.query("""
                SELECT report_id FROM comparison_report
                WHERE store_id=? AND campaign_id=? ORDER BY created_at DESC,report_id DESC
                """, (rs, row) -> rs.getLong(1), storeId, campaignId);
    }

    public long createReport(int storeId, long campaignId, LocalDate rangeStart, LocalDate rangeEnd,
            String datasetHash, String sourceNamespace, int evaluationCount, String algorithmVersion,
            Object assumptions, int actorId) {
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO comparison_report(store_id,campaign_id,test_range_start,test_range_end,
                        dataset_hash,source_namespace,evaluation_count,algorithm_version,assumptions,simulated,created_by)
                    VALUES (?,?,?,?,?,?,?,?,?,TRUE,?)
                    """, new String[] {"report_id"});
            statement.setInt(1, storeId);
            statement.setLong(2, campaignId);
            statement.setDate(3, java.sql.Date.valueOf(rangeStart));
            statement.setDate(4, java.sql.Date.valueOf(rangeEnd));
            statement.setString(5, datasetHash);
            statement.setString(6, sourceNamespace);
            statement.setInt(7, evaluationCount);
            statement.setString(8, algorithmVersion);
            statement.setString(9, writeJson(assumptions));
            statement.setInt(10, actorId);
            return statement;
        }, key);
        return requiredKey(key.getKey(), "report_id");
    }

    public void insertReportLayout(long reportId, int storeId, long layoutId, long layoutVersion,
            LayoutRole role, int hitCount, int hitDenominator, int bundleCount, int bundleDenominator,
            BigDecimal utilityNumerator, BigDecimal utilityDenominator,
            BigDecimal priorityCoverage, int priorityCoverageDenominator) {
        jdbc.update("""
                INSERT INTO comparison_report_layout(report_id,store_id,layout_id,layout_version,role,
                    hit_count,hit_denominator,bundle_conversion_count,bundle_conversion_denominator,
                    captured_utility,captured_utility_denominator,priority_coverage,priority_coverage_denominator)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, reportId, storeId, layoutId, layoutVersion, role.name(), hitCount, hitDenominator,
                bundleCount, bundleDenominator, utilityNumerator, utilityDenominator, priorityCoverage, priorityCoverageDenominator);
    }

    public void insertReportTransactions(long reportId, int storeId, List<Integer> transactionIds) {
        if (transactionIds.isEmpty()) return;
        var rows = transactionIds.stream().map(id -> new Object[] {storeId, reportId, id}).toList();
        jdbc.batchUpdate("INSERT INTO comparison_report_transaction(store_id,report_id,transaction_id) VALUES (?,?,?)", rows);
    }

    public ReportRow report(int storeId, long reportId) {
        var rows = jdbc.query("SELECT r.*,c.utility_snapshot_id,c.source_mining_run_id FROM comparison_report r "
                + "JOIN campaign c ON c.store_id=r.store_id AND c.campaign_id=r.campaign_id "
                + "WHERE r.store_id=? AND r.report_id=?", REPORT, storeId, reportId);
        if (rows.isEmpty()) throw new ApiException(404, "Campaign report not found");
        return rows.get(0);
    }

    public List<ReportLayoutRow> reportLayouts(int storeId, long reportId) {
        return jdbc.query("""
                SELECT layout_id,layout_version,role,hit_count,hit_denominator,
                    bundle_conversion_count,bundle_conversion_denominator,
                    captured_utility,captured_utility_denominator,priority_coverage,priority_coverage_denominator
                FROM comparison_report_layout WHERE store_id=? AND report_id=? ORDER BY role
                """, (rs, row) -> new ReportLayoutRow(rs.getLong("layout_id"), rs.getLong("layout_version"),
                LayoutRole.valueOf(rs.getString("role")), rs.getInt("hit_count"), rs.getInt("hit_denominator"),
                rs.getInt("bundle_conversion_count"), rs.getInt("bundle_conversion_denominator"),
                rs.getBigDecimal("captured_utility"), rs.getBigDecimal("captured_utility_denominator"),
                rs.getBigDecimal("priority_coverage"), rs.getObject("priority_coverage_denominator", Integer.class)),
                storeId, reportId);
    }

    public List<ReportRow> reports(int storeId, long campaignId, int page, int pageSize) {
        return jdbc.query("""
                SELECT r.*,c.utility_snapshot_id,c.source_mining_run_id FROM comparison_report r
                JOIN campaign c ON c.store_id=r.store_id AND c.campaign_id=r.campaign_id
                WHERE r.store_id=? AND r.campaign_id=?
                ORDER BY r.created_at DESC,r.report_id DESC LIMIT ? OFFSET ?
                """, REPORT, storeId, campaignId, pageSize, (long) page * pageSize);
    }

    public long countReports(int storeId, long campaignId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM comparison_report WHERE store_id=? AND campaign_id=?",
                Long.class, storeId, campaignId);
    }

    public List<ReportLayoutRow> reportLayoutsForCampaign(int storeId, long campaignId, long reportId) {
        report(storeId, reportId);
        var count = jdbc.queryForObject("SELECT COUNT(*) FROM comparison_report WHERE store_id=? AND campaign_id=? AND report_id=?",
                Integer.class, storeId, campaignId, reportId);
        if (count == null || count != 1) throw new ApiException(404, "Campaign report not found");
        return reportLayouts(storeId, reportId);
    }

    public long reportLayoutVersion(int storeId, long reportId, long layoutId, LayoutRole role) {
        var rows = jdbc.query("""
                SELECT layout_version FROM comparison_report_layout
                WHERE store_id=? AND report_id=? AND layout_id=? AND role=?
                """, (rs, row) -> rs.getLong(1), storeId, reportId, layoutId, role.name());
        if (rows.isEmpty()) throw new ApiException(404, "Campaign report layout not found");
        return rows.get(0);
    }

    public long totalReportsInCampaign(int storeId, long campaignId, long reportId) {
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM comparison_report WHERE store_id=? AND campaign_id=? AND report_id=?
                """, Long.class, storeId, campaignId, reportId);
        return count == null ? 0 : count;
    }

    public void evaluationRows(int storeId, int snapshotId, Timestamp from, Timestamp to,
            RowCallbackHandler handler) {
        jdbc.query("""
                SELECT t.transaction_id,t.occurred_at,i.product_id,i.quantity,i.unit_price,i.unit_cost
                FROM sales_transaction t
                JOIN transaction_item i ON i.store_id=t.store_id AND i.transaction_id=t.transaction_id
                WHERE t.store_id=? AND t.status='COMPLETED' AND t.f03_eligible=TRUE
                  AND t.occurred_at>=? AND t.occurred_at<?
                  AND NOT EXISTS (
                      SELECT 1 FROM utility_matrix_item m
                      WHERE m.snapshot_id=? AND m.transaction_id=t.transaction_id
                  )
                ORDER BY t.transaction_id,i.product_id
                """, handler, storeId, from, to, snapshotId);
    }

    public void insertEvaluationTransactionIds(long reportId, int storeId, int snapshotId,
            Timestamp from, Timestamp to) {
        jdbc.update("""
                INSERT INTO comparison_report_transaction(store_id,report_id,transaction_id)
                SELECT t.store_id,?,t.transaction_id
                FROM sales_transaction t
                WHERE t.store_id=? AND t.status='COMPLETED' AND t.f03_eligible=TRUE
                  AND t.occurred_at>=? AND t.occurred_at<?
                  AND EXISTS (SELECT 1 FROM transaction_item i
                              WHERE i.store_id=t.store_id AND i.transaction_id=t.transaction_id)
                  AND NOT EXISTS (
                      SELECT 1 FROM utility_matrix_item m
                      WHERE m.snapshot_id=? AND m.transaction_id=t.transaction_id
                  )
                """, reportId, storeId, from, to, snapshotId);
    }

    private String writeJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize layout or report evidence", e);
        }
    }

    private static long requiredKey(Number key, String name) {
        if (key == null) throw new IllegalStateException("Database did not return generated " + name);
        return key.longValue();
    }

    boolean defaultBuyAgain(int store) {
        return jdbc.queryForObject("SELECT industry IN ('FOOD_BEVERAGE','COSMETICS') FROM store WHERE store_id=?",
                Boolean.class, store);
    }

    void updatePersonalisation(CampaignRow row, boolean enabled, boolean buyAgain) {
        int updated = jdbc.update("""
                UPDATE campaign SET personalisation_enabled=?,buy_again_enabled=?,version=version+1
                WHERE store_id=? AND campaign_id=? AND status='DRAFT' AND version=?
                """, enabled, buyAgain, row.storeId(), row.id(), row.version());
        if (updated != 1) throw new vn.edu.fpt.paspm.common.ApiException(409, "Campaign version is stale");
    }

    private static CampaignRow campaign(ResultSet rs) throws SQLException {
        return new CampaignRow(rs.getLong("campaign_id"), rs.getInt("store_id"), rs.getObject("utility_snapshot_id", Integer.class),
                nullableLong(rs, "source_mining_run_id"),
                rs.getString("name"), CampaignStatus.valueOf(rs.getString("status")), rs.getLong("version"),
                nullableLong(rs, "layout_a_id"), nullableLong(rs, "layout_b_id"),
                nullableLong(rs, "selected_layout_id"), rs.getString("decision") == null
                        ? null : CampaignDecision.valueOf(rs.getString("decision")),
                nullableLong(rs, "decision_report_id"),
                instant(rs, "created_at"), instant(rs, "published_at"), instant(rs, "activated_at"),
                instant(rs, "ended_at"),
                rs.getString("campaign_source") == null ? null : CampaignSource.valueOf(rs.getString("campaign_source")),
                rs.getString("priority_mode") == null ? null
                        : PrioritySectionRanking.Mode.valueOf(rs.getString("priority_mode")),
                rs.getObject("priority_reference_date", LocalDate.class),
                rs.getBoolean("personalisation_enabled"), rs.getBoolean("buy_again_enabled"));
    }

    private static LayoutRow layout(ResultSet rs) throws SQLException {
        return new LayoutRow(rs.getLong("layout_id"), rs.getInt("store_id"), rs.getLong("campaign_id"),
                rs.getObject("utility_snapshot_id", Integer.class), LayoutRole.valueOf(rs.getString("role")),
                LayoutStatus.valueOf(rs.getString("status")), rs.getLong("version"), rs.getString("name"),
                rs.getString("baseline_params"), instant(rs, "created_at"), instant(rs, "updated_at"));
    }

    private static ReportRow report(ResultSet rs) throws SQLException {
        return new ReportRow(rs.getLong("report_id"), rs.getLong("campaign_id"),
                rs.getInt("utility_snapshot_id"), nullableLong(rs, "source_mining_run_id"),
                rs.getDate("test_range_start").toLocalDate(),
                rs.getDate("test_range_end").toLocalDate(), rs.getInt("created_by"), rs.getString("source_namespace"),
                rs.getString("dataset_hash"), rs.getInt("evaluation_count"), rs.getBoolean("simulated"),
                rs.getString("algorithm_version"), rs.getString("assumptions"), instant(rs, "created_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Long nullableLong(ResultSet rs, int column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
