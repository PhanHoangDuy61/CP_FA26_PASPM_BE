package vn.edu.fpt.paspm.layout;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.fpt.paspm.catalog.CatalogAccess;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.RecType;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.RecView;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.ReviewStatus;
import vn.edu.fpt.paspm.recommendation.ProductEligibilityService;
import vn.edu.fpt.paspm.recommendation.RecommendationService;
import vn.edu.fpt.paspm.recommendation.RecommendationVersionedContracts.ProductEligibilityV2;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.EligibilityStatus;
import vn.edu.fpt.paspm.utility.UtilitySnapshotService;
import vn.edu.fpt.paspm.storefront.StorefrontRepository;
import vn.edu.fpt.paspm.storefront.StorefrontRepository.AvailabilityRow;
import static vn.edu.fpt.paspm.layout.LayoutContracts.*;
import static vn.edu.fpt.paspm.layout.LayoutCampaignRepository.*;

@Service
public class LayoutCampaignService {
    private static final String STOCK = "STOCK";
    private static final String SOURCE_NAMESPACE = "F04_DATABASE_V1";
    private static final String SIMULATION_VERSION = "OFFLINE_REPLAY_V4";
    static final String BASELINE_V1 = "F07_BASELINE_V1", BASELINE_V2 = "F07_BASELINE_V2";
    private static final int PAGE_MAX = 100;

    private final CatalogAccess access;
    private final UtilitySnapshotService snapshots;
    private final RecommendationService recommendations;
    private final ProductEligibilityService productEligibility;
    private final LayoutCampaignRepository repository;
    private final LayoutRules rules;
    private final CampaignPromotionService promotions;
    private final OfflineLayoutSimulation simulation;
    private final ObjectMapper json;
    private final ZoneId storeZone;
    private final PrioritySectionRanking priorityRanking;
    private final LayoutCapacityPolicy capacities;
    private final StorefrontRepository stock;

    public LayoutCampaignService(CatalogAccess access, UtilitySnapshotService snapshots,
            RecommendationService recommendations, ProductEligibilityService productEligibility,
            LayoutCampaignRepository repository, CampaignPromotionService promotions,
            LayoutRules rules, OfflineLayoutSimulation simulation, ObjectMapper json,
            PrioritySectionRanking priorityRanking, LayoutCapacityPolicy capacities, StorefrontRepository stock,
            @Value("${paspm.store-time-zone:Asia/Ho_Chi_Minh}") String storeTimeZone) {
        this.access = access;
        this.snapshots = snapshots;
        this.recommendations = recommendations;
        this.productEligibility = productEligibility;
        this.repository = repository;
        this.promotions = promotions;
        this.rules = rules;
        this.simulation = simulation;
        this.json = json;
        this.priorityRanking = priorityRanking;
        this.capacities = capacities;
        this.stock = stock;
        this.storeZone = ZoneId.of(storeTimeZone);
    }

    @Transactional(readOnly = true)
    public Page<LayoutSummary> layouts(Jwt jwt, Long campaignId, int page, int pageSize) {
        pagination(page, pageSize);
        int store = access.currentStoreId(jwt);
        if (campaignId != null) repository.campaign(store, campaignId, false);
        List<LayoutSummary> rows = repository.layouts(store, campaignId, page, pageSize).stream()
                .map(LayoutCampaignService::summary).toList();
        return new Page<>(rows, page, pageSize, repository.countLayouts(store, campaignId));
    }

    @Transactional(readOnly = true)
    public LayoutView layout(Jwt jwt, long layoutId) {
        int store = access.currentStoreId(jwt);
        return layoutView(jwt, repository.layout(store, layoutId, false));
    }

    @Transactional(readOnly = true)
    public LayoutView preview(Jwt jwt, long layoutId) {
        return layout(jwt, layoutId);
    }

    @Transactional(readOnly = true)
    public LayoutPolicyView policy() {
        var legacy = rules.policy();
        return new LayoutPolicyView(legacy.utilityScoreLabel(), legacy.utilityScoreDefinition(),
                legacy.capacityPolicy(), legacy.zones(), capacities.current());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<SnapshotProductOption> snapshotProducts(Jwt jwt, int snapshotId, String query,
            int page, int pageSize) {
        pagination(page, pageSize);
        if (query == null || query.length() > 180) throw new ApiException(400, "q must be at most 180 characters");
        int store = access.currentStoreId(jwt);
        snapshots.get(jwt, snapshotId);
        List<SnapshotProductRow> rows = repository.snapshotProducts(store, snapshotId, query, page, pageSize);
        List<Integer> ids = rows.stream().map(SnapshotProductRow::productId).toList();
        Map<Integer, ProductEligibilityV2> current = productEligibility.checkForLayout(store, ids).products().stream()
                .collect(java.util.stream.Collectors.toMap(ProductEligibilityV2::productId, item -> item));
        var items = new ArrayList<SnapshotProductOption>();
        for (SnapshotProductRow row : rows) {
            ProductEligibilityV2 live = current.get(row.productId());
            List<String> errors = productValidationErrors(row.productId(), row.productStatus(), row.deleted(), live);
            items.add(new SnapshotProductOption(row.productId(), row.sku(), row.productName(),
                    row.productStatus(), row.deleted(), live == null ? 0 : live.sellableQuantity(),
                    row.snapshotWeightedUtility(), errors.isEmpty(), errors));
        }
        return new Page<>(List.copyOf(items), page, pageSize,
                repository.countSnapshotProducts(store, snapshotId, query));
    }

    /**
     * Options for Layout B. With {@code miningRunId} (DEC-20261130-04) only APPROVED, currently eligible recommendations
     * sourced from that COMPLETED Analysis are returned; {@code snapshotId} alone keeps the legacy snapshot-scoped listing.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<RecommendationOption> recommendationOptions(Jwt jwt, Long miningRunId, Integer snapshotId,
            int page, int pageSize) {
        pagination(page, pageSize);
        int store = access.currentStoreId(jwt);
        int scopeSnapshot;
        if (miningRunId != null) {
            scopeSnapshot = resolveAnalysis(store, miningRunId, snapshotId).snapshotId();
        } else if (snapshotId != null) {
            snapshots.get(jwt, snapshotId);
            scopeSnapshot = snapshotId;
        } else {
            throw new ApiException(400, "Either miningRunId or snapshotId is required", "ANALYSIS_OR_SNAPSHOT_REQUIRED");
        }
        var eligible = new ArrayList<RecommendationOption>();
        for (Long id : repository.approvedRecommendationIds(store, scopeSnapshot, miningRunId)) {
            RecView current = recommendations.get(jwt, id);
            if (current.snapshotId() == scopeSnapshot && current.reviewStatus() == ReviewStatus.APPROVED
                    && current.readyForConsumption()) {
                eligible.add(new RecommendationOption(current.recommendationId(), current.snapshotId(),
                        current.type(), current.productIds(), current.utility(), current.version(), crossSellSourceAnchor(current)));
            }
        }
        eligible.sort(Comparator.comparingLong(RecommendationOption::recommendationId));
        int start = (int) Math.min((long) page * pageSize, eligible.size());
        int end = Math.min(start + pageSize, eligible.size());
        return new Page<>(List.copyOf(eligible.subList(start, end)), page, pageSize, eligible.size());
    }

    /** COMPLETED Analyses of the caller's Store whose Snapshot is READY, newest run first. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<AnalysisOption> analyses(Jwt jwt, int page, int pageSize) {
        pagination(page, pageSize);
        int store = access.currentStoreId(jwt);
        List<AnalysisOption> items = repository.completedAnalyses(store, page, pageSize).stream()
                .map(row -> new AnalysisOption(row.runId(), row.requestId(), row.snapshotId(), row.minUtilMode(),
                        row.minUtilValue(), row.completedAt(), row.rangeStart(), row.rangeEnd(),
                        repository.approvedRecommendationCount(store, row.runId())))
                .toList();
        return new Page<>(items, page, pageSize, repository.countCompletedAnalyses(store));
    }

    /**
     * Resolves and validates the Analysis a campaign (or an options query) is based on. Order: exists in the caller's
     * Store (404), run COMPLETED (409), its Snapshot READY (409), an optional request snapshotId matches (400).
     */
    private AnalysisRow resolveAnalysis(int store, Long miningRunId, Integer requestedSnapshotId) {
        if (miningRunId == null) {
            throw new ApiException(400, "miningRunId is required: select a COMPLETED Analysis", "MINING_RUN_REQUIRED");
        }
        AnalysisRow run = repository.analysis(store, miningRunId);
        if (run == null) throw new ApiException(404, "Analysis not found");
        if (!"COMPLETED".equals(run.runStatus())) {
            throw new ApiException(409, "Analysis " + miningRunId + " is " + run.runStatus() + "; only a COMPLETED Analysis can be used",
                    "ANALYSIS_NOT_COMPLETED");
        }
        if (!"READY".equals(run.snapshotStatus())) {
            throw new ApiException(409, "The Snapshot of Analysis " + miningRunId + " is not READY", "ANALYSIS_SNAPSHOT_NOT_READY");
        }
        if (requestedSnapshotId != null && requestedSnapshotId != run.snapshotId()) {
            throw new ApiException(400, "snapshotId " + requestedSnapshotId + " does not match the Snapshot " + run.snapshotId()
                    + " of Analysis " + miningRunId, "ANALYSIS_SNAPSHOT_MISMATCH");
        }
        return run;
    }

    private static AnalysisSummary analysisSummary(AnalysisRow run) {
        return new AnalysisSummary(run.runId(), run.requestId(), run.snapshotId(), run.minUtilMode(), run.minUtilValue(),
                run.completedAt(), run.rangeStart(), run.rangeEnd());
    }

    private static ApiException notFromAnalysis(long recommendationId, long miningRunId) {
        return new ApiException(400, "Recommendation " + recommendationId + " does not come from Analysis " + miningRunId,
                "RECOMMENDATION_NOT_FROM_ANALYSIS");
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public CampaignView createCampaign(Jwt jwt, CreateCampaignRequest request) {
        int store = access.currentStoreId(jwt);
        int actor = actorId(jwt);
        AnalysisRow analysis = resolveAnalysis(store, request.miningRunId(), request.snapshotId());
        int snapshotId = analysis.snapshotId();
        snapshots.get(jwt, snapshotId);
        List<Integer> ranked = repository.baselineProducts(store, snapshotId);
        if (ranked.isEmpty()) throw new ApiException(400, "A campaign requires a nonempty READY utility snapshot");
        List<Integer> baseline = rules.baselineSelection(ranked);
        List<PlacementBlock> baselineBlocks = baselineBlocks(baseline);
        rules.requireCapacity(baselineBlocks);
        List<PlacementBlock> blocks = recommendationBlocks(jwt, store, snapshotId, analysis.runId(), request.recommendationIds());
        for (PlacementBlock block : blocks) {
            if (new HashSet<>(block.productIds()).size() != block.productIds().size()) {
                throw new ApiException(400, "A product may appear only once in a block");
            }
        }
        rules.requireCapacity(blocks);

        repository.lockStore(store);
        long campaignId = repository.createCampaign(store, snapshotId, analysis.runId(), request.name(), actor);
        repository.history(store, campaignId, null, CampaignStatus.DRAFT, actor, null, Map.of("created", true));
        Integer k = rules.baselineK();
        String baselineParams = k == null
                ? writeJson(Map.of("ruleVersion", BASELINE_V1,
                        "ordering", "COUNT(DISTINCT transaction_id) DESC, product_id ASC",
                        "score", "number of snapshot transactions containing each product"))
                : writeJson(Map.of("ruleVersion", BASELINE_V2,
                        "ordering", "COUNT(DISTINCT transaction_id) DESC, product_id ASC",
                        "score", "number of snapshot transactions containing each product",
                        "k", k, "candidateProducts", ranked.size()));
        long layoutAId = repository.insertLayout(store, campaignId, snapshotId, LayoutRole.A,
                LayoutStatus.READY, "A Baseline", baselineParams, actor);
        long layoutBId = repository.insertLayout(store, campaignId, snapshotId, LayoutRole.B,
                LayoutStatus.DRAFT, "B Recommendations", null, actor);
        repository.insertBaselinePlacements(store, layoutAId, snapshotId, baseline);
        repository.replacePlacements(store, layoutBId, snapshotId, blocks);
        repository.setCampaignLayouts(store, campaignId, layoutAId, layoutBId);
        saveInitialRevision(store, layoutAId, actor);
        saveInitialRevision(store, layoutBId, actor);
        return campaignView(repository.campaign(store, campaignId, false));
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public CampaignView createPriorityCampaign(Jwt jwt, CreatePriorityCampaignRequest request) {
        int store = access.currentStoreId(jwt);
        int actor = actorId(jwt);
        Integer snapshot = null;
        Long run = null;
        List<PlacementBlock> blocks = List.of();
        List<Long> ids = request.recommendationIds() == null ? List.of() : request.recommendationIds();
        if (request.source() == CampaignSource.ANALYSIS) {
            AnalysisRow analysis = resolveAnalysis(store, request.miningRunId(), null);
            snapshot = analysis.snapshotId();
            run = analysis.runId();
            snapshots.get(jwt, snapshot);
            if (repository.baselineProducts(store, snapshot).isEmpty()) {
                throw new ApiException(400, "A campaign requires a nonempty READY utility snapshot");
            }
            blocks = recommendationBlocks(jwt, store, snapshot, run, ids);
            requireCapacity(capacities.current().violations(blocks.stream()
                    .flatMap(block -> block.productIds().stream()
                            .map(product -> new LayoutCapacityPolicy.Placement(block.zone(), block.blockNo()))).toList()));
        } else if (request.miningRunId() != null || !ids.isEmpty()) {
            throw new ApiException(400, "Operational campaigns do not accept Analysis or recommendations");
        }
        repository.lockStore(store);
        LocalDate referenceDate = LocalDate.now(storeZone);
        long campaign = repository.createPriorityCampaign(store, snapshot, run, request, referenceDate, actor);
        long a = repository.insertLayout(store, campaign, snapshot, LayoutRole.A, LayoutStatus.DRAFT,
                "A Priority", writeJson(Map.of("ruleVersion", PrioritySectionRanking.POLICY_VERSION,
                        "mode", request.priorityMode(), "referenceDate", referenceDate)), actor);
        Long b = null;
        if (request.source() == CampaignSource.ANALYSIS) {
            b = repository.insertLayout(store, campaign, snapshot, LayoutRole.B, LayoutStatus.DRAFT,
                    "B Recommendations", null, actor);
            repository.replacePlacements(store, b, snapshot, blocks);
            saveInitialRevision(store, b, actor);
        }
        repository.setCampaignLayouts(store, campaign, a, b);
        saveInitialRevision(store, a, actor);
        repository.history(store, campaign, null, CampaignStatus.DRAFT, actor, null,
                Map.of("created", true, "source", request.source().name()));
        return campaignView(repository.campaign(store, campaign, false));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PrioritySectionRanking.Ranking prioritySuggestions(Jwt jwt, long layoutId, PrioritySectionRanking.Mode mode) {
        int store = access.currentStoreId(jwt);
        LayoutRow layout = repository.layout(store, layoutId, false);
        CampaignRow campaign = repository.campaign(store, layout.campaignId(), false);
        if (campaign.source() == null) throw new ApiException(409, "This historical layout has no priority sections");
        return priorityRanking.rank(store, campaign.priorityReferenceDate(), mode == null ? campaign.priorityMode() : mode);
    }

    @Transactional(readOnly = true)
    public Page<CampaignView> campaigns(Jwt jwt, int page, int pageSize) {
        pagination(page, pageSize);
        int store = access.currentStoreId(jwt);
        List<CampaignRow> campaigns = repository.campaigns(store, page, pageSize);
        Map<Long, CampaignRejectionView> unresolved = repository.unresolvedRejections(store, campaigns);
        List<CampaignView> rows = campaigns.stream()
                .map(row -> campaignView(row, unresolved.get(row.id()))).toList();
        return new Page<>(rows, page, pageSize, repository.countCampaigns(store));
    }

    @Transactional(readOnly = true)
    public CampaignView campaign(Jwt jwt, long campaignId) {
        int store = access.currentStoreId(jwt);
        return campaignView(repository.campaign(store, campaignId, false));
    }

    @Transactional
    public LayoutView savePlacements(Jwt jwt, long layoutId, SavePlacementsRequest request) {
        int store = access.currentStoreId(jwt);
        LayoutRow observed = repository.layout(store, layoutId, false);
        CampaignRow campaign = repository.campaign(store, observed.campaignId(), true);
        LayoutRow layout = repository.layout(store, layoutId, true);
        requireDraft(campaign);
        if (campaign.source() == null) requireB(layout);
        requireVersion(layout.version(), request.expectedVersion(), "Layout version is stale");
        List<PlacementRow> previous = repository.placements(store, layoutId);
        List<Long> placementIds = retainedPlacementIds(previous, request.placements());
        Map<String, PriorityPlacementEvidence> freshEvidence = Map.of();
        Map<Long, PriorityPlacementEvidence> previousEvidence = Map.of();
        if (campaign.source() == null) {
            validatePlacements(jwt, store, layout.snapshotId(), campaign.sourceMiningRunId(), request.placements());
            requireCapacity(rules.capacityErrorsForPlacements(request.placements()));
        } else {
            validatePriorityPlacements(jwt, campaign, layout, request.placements());
            previousEvidence = repository.priorityEvidence(layout);
            freshEvidence = priorityEvidenceForSave(campaign, request.placements(), placementIds, previousEvidence);
        }

        repository.updateLayoutVersion(store, layoutId, layout.version());
        repository.updateLayoutState(store, layoutId, LayoutStatus.DRAFT);
        repository.replaceIndividualPlacements(store, layoutId, layout.snapshotId(), request.placements(), placementIds);
        List<PlacementRow> saved = repository.placements(store, layoutId);
        if (campaign.source() == null) {
            repository.saveRevision(store, layoutId, layout.version() + 1, saved, actorId(jwt), hash(saved));
        } else {
            Map<Long, PriorityPlacementEvidence> frozen = new LinkedHashMap<>();
            for (PlacementRow row : saved) {
                if (!priorityZone(row.zone())) continue;
                PriorityPlacementEvidence evidence = previousEvidence.get(row.placementId());
                if (evidence == null || !evidence.source().equals(row.zone())) {
                    evidence = freshEvidence.get(priorityKey(row.zone(), row.productId()));
                }
                frozen.put(row.placementId(), evidence);
            }
            repository.saveRevision(store, layoutId, layout.version() + 1, saved, actorId(jwt),
                    hash(List.of(saved, frozen)), frozen);
        }
        repository.clearCampaignDecision(store, campaign.id());
        return layoutView(jwt, repository.layout(store, layoutId, false));
    }

    private static void requireCapacity(List<String> errors) {
        if (!errors.isEmpty()) throw new ApiException(400, String.join("; ", errors));
    }

    private static boolean priorityZone(String zone) {
        return "EXPIRY".equals(zone) || "SEASONAL".equals(zone) || STOCK.equals(zone);
    }

    private static boolean operationalZone(String zone) {
        return priorityZone(zone) || "PROMOTION".equals(zone);
    }

    private static String priorityKey(String zone, int productId) {
        return zone + ":" + productId;
    }

    private Map<String, PriorityPlacementEvidence> priorityEvidenceForSave(CampaignRow campaign,
            List<PlacementRequest> placements, List<Long> ids, Map<Long, PriorityPlacementEvidence> previous) {
        var missing = new HashSet<String>();
        for (int i = 0; i < placements.size(); i++) {
            var row = placements.get(i);
            if (!priorityZone(row.zone())) continue;
            var evidence = ids.get(i) == null ? null : previous.get(ids.get(i));
            if (evidence == null || !evidence.source().equals(row.zone())) missing.add(priorityKey(row.zone(), row.productId()));
        }
        if (missing.isEmpty()) return Map.of();
        var rank = priorityRanking.rank(campaign.storeId(), campaign.priorityReferenceDate(),
                PrioritySectionRanking.Mode.COMBINED);
        Map<String, PriorityPlacementEvidence> result = new HashMap<>();
        rank.expiry().forEach(row -> result.put(priorityKey("EXPIRY", row.productId()), new PriorityPlacementEvidence(
                "EXPIRY", rank.policyVersion(), rank.referenceDate(), row.position(), row.batches(), List.of(), null, null)));
        rank.seasonal().forEach(row -> result.put(priorityKey("SEASONAL", row.productId()), new PriorityPlacementEvidence(
                "SEASONAL", rank.policyVersion(), rank.referenceDate(), row.position(), List.of(), row.seasons(), null, null)));
        rank.stock().forEach(row -> result.put(priorityKey(STOCK, row.productId()), new PriorityPlacementEvidence(
                STOCK, rank.policyVersion(), rank.referenceDate(), row.position(), List.of(), List.of(),
                row.stockPriority(), row.sellableQuantity())));
        if (!result.keySet().containsAll(missing)) {
            throw new ApiException(409, "A selected priority product is not eligible in its section on the reference date");
        }
        return result;
    }

    private void validatePriorityPlacements(Jwt jwt, CampaignRow campaign, LayoutRow layout, List<PlacementRequest> rows) {
        var ids = rows.stream().map(PlacementRequest::productId).distinct().toList();
        repository.requireProductsInStore(layout.storeId(), ids);
        Map<Integer, AvailabilityRow> usable = stock.availability(layout.storeId(), ids, LocalDate.now(storeZone));
        var positions = new HashSet<String>();
        var blockProducts = new HashSet<String>();
        Map<Long, RecView> recommendationsById = new HashMap<>();
        Set<Long> sourced = campaign.sourceMiningRunId() == null ? Set.of() : repository.recommendationIdsSourcedByRun(
                layout.storeId(), campaign.sourceMiningRunId(), rows.stream().map(PlacementRequest::sourceRecommendationId)
                        .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet()));
        Map<Integer, BigDecimal> snapshot = layout.snapshotId() == null ? Map.of()
                : repository.weightedUtilityByProduct(layout.snapshotId());
        for (var row : rows) {
            boolean operational = operationalZone(row.zone());
            if (!operational && (layout.role() != LayoutRole.B || !rules.isEditableZone(row.zone()))) {
                throw new ApiException(400, "Unsupported zone for this layout: " + row.zone());
            }
            if (!positions.add(row.zone() + ":" + row.position()) ||
                    !blockProducts.add(row.zone() + ":" + row.blockNo() + ":" + row.productId())) {
                throw new ApiException(400, "Duplicate product in a block or duplicate position in a section");
            }
            if (!sellable(usable.get(row.productId()))) throw new ApiException(409, "Product is not currently sellable");
            if (operational) {
                if (row.sourceRecommendationId() != null) throw new ApiException(400, "Operational placements do not accept recommendations");
                continue;
            }
            if (!snapshot.containsKey(row.productId())) throw new ApiException(400, "Product is not present in the selected utility snapshot");
            if (row.sourceRecommendationId() != null) {
                long id = row.sourceRecommendationId();
                RecView source = recommendationsById.computeIfAbsent(id, key -> requireApprovedRecommendation(jwt, key, layout.snapshotId()));
                if (!sourced.contains(id)) throw notFromAnalysis(id, campaign.sourceMiningRunId());
                if (!source.productIds().contains(row.productId()) || !rules.zone(source.type()).equals(row.zone())) {
                    throw new ApiException(409, "Product or section does not match its source recommendation");
                }
            }
        }
    }

    private static boolean sellable(AvailabilityRow row) {
        return row != null && row.productActive() && !row.missingRequiredExpiry() && row.sellableQuantity() > 0;
    }

    @Transactional
    public LayoutView readyLayout(Jwt jwt, long layoutId, TransitionRequest request) {
        int store = access.currentStoreId(jwt);
        LayoutRow observed = repository.layout(store, layoutId, false);
        CampaignRow campaign = repository.campaign(store, observed.campaignId(), true);
        LayoutRow layout = repository.layout(store, layoutId, true);
        requireDraft(campaign);
        if (campaign.source() == null) requireB(layout);
        requireVersion(layout.version(), request.expectedVersion(), "Layout version is stale");
        LayoutView current = layoutView(jwt, layout);
        if (!current.valid()) throw new ApiException(409, validationMessage(current));
        if (layout.status() == LayoutStatus.READY) return current;
        repository.updateLayoutState(store, layoutId, LayoutStatus.READY);
        return layoutView(jwt, repository.layout(store, layoutId, false));
    }

    @Transactional(readOnly = true)
    public Page<CampaignReportView> reports(Jwt jwt, long campaignId, int page, int pageSize) {
        pagination(page, pageSize);
        int store = access.currentStoreId(jwt);
        repository.campaign(store, campaignId, false);
        List<CampaignReportView> rows = repository.reports(store, campaignId, page, pageSize).stream()
                .map(row -> reportView(store, row)).toList();
        return new Page<>(rows, page, pageSize, repository.countReports(store, campaignId));
    }

    @Transactional(readOnly = true)
    public CampaignReportView report(Jwt jwt, long reportId) {
        int store = access.currentStoreId(jwt);
        return reportView(store, repository.report(store, reportId));
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public CampaignReportView simulate(Jwt jwt, long campaignId, SimulationRequest request) {
        int store = access.currentStoreId(jwt);
        int actor = actorId(jwt);
        repository.lockStore(store);
        CampaignRow campaign = repository.campaign(store, campaignId, true);
        if (campaign.status() != CampaignStatus.DRAFT) throw new ApiException(409, "Only DRAFT campaigns can be simulated");
        requireVersion(campaign.version(), request.expectedCampaignVersion(), "Campaign version is stale");
        if (campaign.layoutBId() == null) {
            throw new ApiException(409, "Offline simulation requires Layout B", "SIMULATION_UNAVAILABLE_NO_LAYOUT_B");
        }
        LayoutRow layoutA = repository.layout(store, campaign.layoutAId(), true);
        LayoutRow layoutB = repository.layout(store, campaign.layoutBId(), true);
        requireVersion(layoutA.version(), request.expectedLayoutAVersion(), "Layout A version is stale");
        requireVersion(layoutB.version(), request.expectedLayoutBVersion(), "Layout B version is stale");
        if (layoutA.role() != LayoutRole.A || layoutA.status() != LayoutStatus.READY
                || layoutB.role() != LayoutRole.B || layoutB.status() != LayoutStatus.READY) {
            throw new ApiException(409, "Both layouts must be READY before offline simulation");
        }
        LayoutView viewA = layoutView(jwt, layoutA);
        LayoutView viewB = layoutView(jwt, layoutB);
        if (!viewA.valid() || !viewB.valid()) throw new ApiException(409, "Both layouts must be currently valid before simulation");
        if (request.rangeStart().isAfter(request.rangeEnd())) {
            throw new ApiException(400, "rangeStart must not exceed rangeEnd");
        }
        var snapshot = snapshots.get(jwt, campaign.snapshotId());
        if (!request.rangeStart().isAfter(snapshot.rangeEnd())) {
            throw new ApiException(400, "Simulation rangeStart must be after the utility snapshot rangeEnd");
        }

        var placementsA = repository.placements(store, layoutA.id());
        var placementsB = repository.placements(store, layoutB.id());
        Set<Integer> productsB = productSet(placementsB);
        List<Integer> orderedA = orderedProducts(placementsA);
        boolean priorityReplay = campaign.source() != null;
        Set<Integer> productsA = priorityReplay ? productSet(placementsA)
                : Set.copyOf(LayoutRules.equalSizePrefix(orderedA, productsB.size()));
        var priorities = repository.snapshotPriorityByProduct(store, campaign.snapshotId());
        BigDecimal priorityCoverageA = priorityCoverage(productsA, priorities);
        BigDecimal priorityCoverageB = priorityCoverage(productsB, priorities);
        List<Set<Integer>> bundleBlocks = bundleBlocks(placementsB);
        Timestamp from = Timestamp.from(request.rangeStart().atStartOfDay(storeZone).toInstant());
        Timestamp to = Timestamp.from(request.rangeEnd().plusDays(1).atStartOfDay(storeZone).toInstant());
        String split = "F04 completed and F03-eligible transactions strictly after the utility snapshot rangeEnd; exclude every transaction_id in utility_matrix_item for this snapshot";
        OfflineLayoutSimulation.Outcome outcome = priorityReplay
                ? simulation.evaluateSavedLayouts(store, campaign.snapshotId(), from, to,
                        placementsA.stream().map(PlacementRow::productId).toList(),
                        placementsB.stream().map(PlacementRow::productId).toList(), bundleBlocks, split).outcome()
                : simulation.evaluate(store, campaign.snapshotId(), from, to, productsA, productsB, bundleBlocks, split);
        if (outcome.evaluationCount() < 0) throw new IllegalStateException("Negative evaluation count");
        var assumptions = new LinkedHashMap<String, Object>();
        assumptions.put("label", "simulated");
        assumptions.put("interpretation", "Historical replay measures fit to observed demand; it is not a real-user A/B test and does not establish causal impact, forecast revenue, or actual profit.");
        assumptions.put("trainTestSplit", split);
        assumptions.put("duplicateCartRule", "Transactions are distinct by transaction ID; identical cart contents are retained.");
        assumptions.put("baseUtility", "F03 UtilityMath.base: (unit_price - unit_cost) * quantity, rounded HALF_UP to 6 decimals.");
        assumptions.put("capturedUtilityNumerator", "Sum of base utility for purchased product lines whose product is in the layout.");
        assumptions.put("capturedUtilityDenominator", "Sum of base utility for every product line in the evaluation transactions.");
        assumptions.put("zeroDenominator", "rate is null (N/A) when its denominator is zero.");
        assumptions.put("bundleConversion", "A transaction converts when it contains every product in at least one BUNDLE zone block (products with the same blockNo) in the saved B layout revision; source recommendation provenance does not define the simulated block, and FBT is not counted as BUNDLE.");
        assumptions.put("priorityCoverage", "Distinct displayed products with frozen snapshot W > 1 divided by the actual distinct displayed product count on each comparison side. Zero products or an unavailable frozen weight result in null.");
        if (priorityReplay) {
            assumptions.put("comparisonMode", "ACTUAL_SAVED_LAYOUTS");
            assumptions.put("layoutAPlacementCount", placementsA.size());
            assumptions.put("layoutADistinctProductCount", productsA.size());
            assumptions.put("weightedUtilityScore", viewB.weightedUtilityScore());
            assumptions.put("evaluatedHuimProductCount", viewB.evaluatedHuimProductCount());
            assumptions.put("weightedUtilityExplanation", viewB.weightedUtilityExplanation());
        } else {
            assumptions.putAll(LayoutRules.equalSizeAssumptions(productsB.size(), orderedA.size(), baselineK(layoutA)));
        }
        assumptions.put("layoutBPlacementCount", placementsB.size());
        assumptions.put("layoutBDistinctProductCount", productsB.size());

        long reportId = repository.createReport(store, campaignId, request.rangeStart(), request.rangeEnd(),
                outcome.datasetHash(), SOURCE_NAMESPACE, outcome.evaluationCount(), priorityReplay ? OfflineLayoutSimulation.SAVED_LAYOUTS_VERSION : SIMULATION_VERSION,
                assumptions, actor);
        repository.insertReportLayout(reportId, store, layoutA.id(), layoutA.version(), LayoutRole.A,
                outcome.layoutA().hitCount(), outcome.layoutA().denominator(), outcome.layoutA().bundleConversionCount(),
                outcome.layoutA().denominator(), outcome.layoutA().capturedUtilityNumerator(),
                outcome.layoutA().capturedUtilityDenominator(), priorityCoverageA, productsA.size());
        repository.insertReportLayout(reportId, store, layoutB.id(), layoutB.version(), LayoutRole.B,
                outcome.layoutB().hitCount(), outcome.layoutB().denominator(), outcome.layoutB().bundleConversionCount(),
                outcome.layoutB().denominator(), outcome.layoutB().capturedUtilityNumerator(),
                outcome.layoutB().capturedUtilityDenominator(), priorityCoverageB, productsB.size());
        repository.insertEvaluationTransactionIds(reportId, store, campaign.snapshotId(), from, to);
        return reportView(store, repository.report(store, reportId));
    }

    @Transactional
    public CampaignView personalisation(Jwt jwt, long campaignId, PersonalisationRequest request) {
        int store = access.currentStoreId(jwt);
        CampaignRow row = repository.campaign(store, campaignId, true);
        requireDraft(row);
        requireVersion(row.version(), request.expectedVersion(), "Campaign version is stale");
        boolean enabled = request.personalisation();
        boolean repeat = enabled && (request.buyAgain() != null ? request.buyAgain()
                : row.personalisation() ? row.buyAgain() : repository.defaultBuyAgain(store));
        repository.updatePersonalisation(row, enabled, repeat);
        return campaignView(repository.campaign(store, campaignId, false));
    }

    @Transactional
    public CampaignView decide(Jwt jwt, long campaignId, DecisionRequest request) {
        int store = access.currentStoreId(jwt);
        CampaignRow campaign = repository.campaign(store, campaignId, true);
        requireDraft(campaign);
        requireVersion(campaign.version(), request.expectedVersion(), "Campaign version is stale");
        if (campaign.source() == CampaignSource.OPERATIONAL && request.decision() != CampaignDecision.KEEP_A) {
            throw new ApiException(409, "An operational campaign can select only Layout A");
        }
        long selectedId = request.decision() == CampaignDecision.KEEP_A ? requireLayoutId(campaign.layoutAId())
                : requireLayoutId(campaign.layoutBId());
        LayoutRow selected = repository.layout(store, selectedId, true);
        requireSelectedLayout(jwt, selected);
        if (request.reportId() != null) requireCurrentReport(store, campaign, request.reportId());
        repository.updateCampaignDecision(store, campaignId, campaign.version(), request.decision(),
                selectedId, request.reportId());
        repository.history(store, campaignId, CampaignStatus.DRAFT.name(), CampaignStatus.DRAFT,
                actorId(jwt), null, Map.of("decision", request.decision().name(), "reportId",
                        request.reportId() == null ? "" : request.reportId()));
        return campaignView(repository.campaign(store, campaignId, false));
    }

    @Transactional
    public CampaignView publish(Jwt jwt, long campaignId, TransitionRequest request) {
        int store = access.currentStoreId(jwt);
        repository.lockStore(store);
        CampaignRow campaign = repository.campaign(store, campaignId, true);
        requireVersion(campaign.version(), request.expectedVersion(), "Campaign version is stale");
        if (campaign.status() != CampaignStatus.DRAFT || campaign.decision() == null
                || campaign.selectedLayoutId() == null) {
            throw new ApiException(409, "DRAFT campaign requires a recorded A/B decision before publish");
        }
        LayoutRow selected = repository.layout(store, campaign.selectedLayoutId(), true);
        requireSelectedLayout(jwt, selected);
        if (campaign.decisionReportId() != null) requireCurrentReport(store, campaign, campaign.decisionReportId());
        promotions.requirePublishable(store, campaignId, selected.id());
        repository.transitionCampaign(store, campaignId, campaign.version(), CampaignStatus.DRAFT,
                CampaignStatus.PUBLISHED, actorId(jwt));
        repository.history(store, campaignId, CampaignStatus.DRAFT.name(), CampaignStatus.PUBLISHED,
                actorId(jwt), null, Map.of("selectedLayoutId", selected.id()));
        return campaignView(repository.campaign(store, campaignId, false));
    }

    @Transactional
    public CampaignView withdraw(Jwt jwt, long campaignId, TransitionRequest request) {
        int store = access.currentStoreId(jwt);
        CampaignRow campaign = repository.campaign(store, campaignId, true);
        requireVersion(campaign.version(), request.expectedVersion(), "Campaign version is stale");
        if (campaign.status() != CampaignStatus.PUBLISHED) throw new ApiException(409, "Only PUBLISHED campaigns can be withdrawn");
        repository.returnPublishedToDraft(store, campaignId, campaign.version());
        repository.history(store, campaignId, CampaignStatus.PUBLISHED.name(), CampaignStatus.DRAFT,
                actorId(jwt), null, Map.of("withdrawn", true));
        return campaignView(repository.campaign(store, campaignId, false));
    }

    @Transactional
    public CampaignView reject(Jwt jwt, long campaignId, RejectCampaignRequest request) {
        int store = access.currentStoreId(jwt);
        String feedback = trimRejectionFeedback(request.feedback());
        int length = feedback.codePointCount(0, feedback.length());
        if (length < 5 || length > 1000) {
            throw new ApiException(400, "Rejection feedback must contain 5 to 1,000 characters after trimming");
        }

        repository.lockStore(store);
        CampaignRow campaign = repository.campaign(store, campaignId, true);
        requireVersion(campaign.version(), request.expectedVersion(), "Campaign version is stale");
        if (campaign.status() != CampaignStatus.PUBLISHED || campaign.selectedLayoutId() == null) {
            throw new ApiException(409, "Only a published campaign with a selected layout can be rejected");
        }
        LayoutRow selected = repository.layout(store, campaign.selectedLayoutId(), true);
        if (!repository.lockRevision(store, selected.id(), selected.version())) {
            throw new ApiException(409, "The selected layout revision is missing");
        }

        repository.returnPublishedToDraft(store, campaignId, campaign.version());
        repository.recordRejection(store, campaign, selected, actorId(jwt), feedback);
        return campaignView(repository.campaign(store, campaignId, false));
    }

    @Transactional(readOnly = true)
    public List<CampaignRejectionView> rejections(Jwt jwt, long campaignId) {
        int store = access.currentStoreId(jwt);
        repository.campaign(store, campaignId, false);
        return repository.rejections(store, campaignId);
    }

    @Transactional
    public CampaignView activate(Jwt jwt, long campaignId, TransitionRequest request) {
        int store = access.currentStoreId(jwt);
        int actor = actorId(jwt);
        repository.lockStore(store);
        CampaignRow campaign = repository.campaign(store, campaignId, true);
        requireVersion(campaign.version(), request.expectedVersion(), "Campaign version is stale");
        if (campaign.status() != CampaignStatus.PUBLISHED || campaign.selectedLayoutId() == null) {
            throw new ApiException(409, "Only a published campaign with a selected layout can be activated");
        }
        LayoutRow selected = repository.layout(store, campaign.selectedLayoutId(), true);
        requireSelectedLayout(jwt, selected);
        if (campaign.decisionReportId() != null) requireCurrentReport(store, campaign, campaign.decisionReportId());
        promotions.activate(store, campaignId, selected.id(), actor,
                Boolean.TRUE.equals(request.confirmBelowCost()));
        CampaignRow previous = repository.activeCampaign(store, true);
        Long previousId = previous == null ? null : previous.id();
        if (previous != null && previous.id() != campaignId) {
            repository.transitionCampaign(store, previous.id(), previous.version(), CampaignStatus.ACTIVE,
                    CampaignStatus.ENDED, actor);
            repository.history(store, previous.id(), CampaignStatus.ACTIVE.name(), CampaignStatus.ENDED,
                    actor, repository.previousActiveCampaign(store, previous.id()), Map.of("replacedBy", campaignId));
        }
        repository.transitionCampaign(store, campaignId, campaign.version(), CampaignStatus.PUBLISHED,
                CampaignStatus.ACTIVE, actor);
        repository.history(store, campaignId, CampaignStatus.PUBLISHED.name(), CampaignStatus.ACTIVE,
                actor, previousId, Map.of("selectedLayoutId", selected.id()));
        return campaignView(repository.campaign(store, campaignId, false));
    }

    @Transactional
    public CampaignView end(Jwt jwt, long campaignId, TransitionRequest request) {
        int store = access.currentStoreId(jwt);
        int actor = actorId(jwt);
        repository.lockStore(store);
        CampaignRow campaign = repository.campaign(store, campaignId, true);
        requireVersion(campaign.version(), request.expectedVersion(), "Campaign version is stale");
        if (campaign.status() != CampaignStatus.ACTIVE) throw new ApiException(409, "Only ACTIVE campaigns can be ended");
        repository.transitionCampaign(store, campaignId, campaign.version(), CampaignStatus.ACTIVE,
                CampaignStatus.ENDED, actor);
        repository.history(store, campaignId, CampaignStatus.ACTIVE.name(), CampaignStatus.ENDED,
                actor, null, Map.of("ended", true));
        return campaignView(repository.campaign(store, campaignId, false));
    }

    @Transactional
    public ActiveLayoutView rollback(Jwt jwt, long campaignId, TransitionRequest request) {
        int store = access.currentStoreId(jwt);
        int actor = actorId(jwt);
        repository.lockStore(store);
        CampaignRow current = repository.campaign(store, campaignId, true);
        requireVersion(current.version(), request.expectedVersion(), "Campaign version is stale");
        if (current.status() != CampaignStatus.ACTIVE) throw new ApiException(409, "Rollback starts from the currently ACTIVE campaign");
        Long previousId = repository.previousActiveCampaign(store, campaignId);
        if (previousId == null) {
            repository.transitionCampaign(store, campaignId, current.version(), CampaignStatus.ACTIVE,
                    CampaignStatus.ENDED, actor);
            repository.history(store, campaignId, CampaignStatus.ACTIVE.name(), CampaignStatus.ENDED,
                    actor, null, Map.of("rollback", "DEFAULT_LAYOUT"));
            return activeLayout(jwt);
        }
        CampaignRow previous = repository.campaign(store, previousId, true);
        if (previous.status() != CampaignStatus.ENDED || previous.selectedLayoutId() == null) {
            throw new ApiException(409, "Previously active campaign cannot be restored from its current state");
        }
        requireSelectedLayout(jwt, repository.layout(store, previous.selectedLayoutId(), true));
        promotions.requireRestorable(store, previous.id(), previous.selectedLayoutId());
        repository.transitionCampaign(store, campaignId, current.version(), CampaignStatus.ACTIVE,
                CampaignStatus.ENDED, actor);
        repository.history(store, campaignId, CampaignStatus.ACTIVE.name(), CampaignStatus.ENDED,
                actor, previous.id(), Map.of("rollbackTarget", previous.id()));
        repository.transitionCampaign(store, previous.id(), previous.version(), CampaignStatus.ENDED,
                CampaignStatus.ACTIVE, actor);
        repository.history(store, previous.id(), CampaignStatus.ENDED.name(), CampaignStatus.ACTIVE,
                actor, current.id(), Map.of("rollbackFrom", current.id(), "selectedLayoutId", previous.selectedLayoutId()));
        return activeLayout(jwt);
    }

    @Transactional(readOnly = true)
    public ActiveLayoutView activeLayout(Jwt jwt) {
        int store = access.currentStoreId(jwt);
        CampaignRow campaign = repository.activeCampaign(store, false);
        if (campaign == null) return new ActiveLayoutView(true, null, null);
        if (campaign.selectedLayoutId() == null) throw new IllegalStateException("Active campaign has no selected layout");
        LayoutRow layout = repository.layout(store, campaign.selectedLayoutId(), false);
        return new ActiveLayoutView(false, summary(campaign), layoutView(jwt, layout));
    }

    private record PlacementCheck(List<String> errors, Integer crossSellSourceAnchor, boolean legitimateHuim) {}

    private record BlockKey(String zone, int number) {}

    private LayoutView layoutView(Jwt jwt, LayoutRow layout) {
        List<PlacementRow> rows = repository.placements(layout.storeId(), layout.id());
        CampaignRow campaign = repository.campaign(layout.storeId(), layout.campaignId(), false);
        boolean priority = campaign.source() != null;
        Map<Integer, BigDecimal> utilities = layout.snapshotId() == null
                ? Map.of() : repository.weightedUtilityByProduct(layout.snapshotId());
        Map<Long, PriorityPlacementEvidence> evidence = priority ? repository.priorityEvidence(layout) : Map.of();
        Map<Long, PlacementCheck> placementChecks = checkPlacements(jwt, layout, rows, priority);
        Map<BlockKey, List<PlacementRow>> grouped = layout.role() == LayoutRole.B || priority ? groupPlacements(rows) : Map.of();
        var errors = new LinkedHashSet<String>();
        var views = new ArrayList<PlacementView>();
        var distinctProducts = new HashSet<Integer>();
        if ((layout.role() == LayoutRole.B || priority) && rows.isEmpty()) {
            errors.add("Layout " + layout.role() + " must contain at least one product");
        }
        List<PlacementBlock> blocks = layout.role() == LayoutRole.B || priority
                ? grouped.entrySet().stream().map(entry -> new PlacementBlock(null, null,
                        entry.getValue().stream().map(PlacementRow::productId).toList(),
                        entry.getKey().zone(), entry.getKey().number(), entry.getValue().get(0).position())).toList()
                : baselineK(layout) == null ? List.of() : baselineBlocks(rows.stream().map(PlacementRow::productId).toList());
        List<String> capacityErrors = priority
                ? campaign.status() == CampaignStatus.DRAFT ? capacityErrors(rows) : List.of()
                : rules.capacityErrors(blocks);
        errors.addAll(capacityErrors);
        blocks.stream().filter(block -> LayoutRules.needsTwoProducts(block.zone()))
                .filter(block -> !LayoutRules.hasDistinctBundleProducts(block.productIds()))
                .forEach(block -> errors.add(LayoutRules.tooFewProducts(block.zone(), block.blockNo())));
        errors.addAll(duplicateGroupErrors(blocks, grouped, placementChecks));
        for (PlacementRow row : rows) {
            PlacementCheck check = placementChecks.get(row.placementId());
            var rowErrors = new ArrayList<String>();
            if (check != null) rowErrors.addAll(check.errors());
            distinctProducts.add(row.productId());
            BigDecimal utility = utilities.get(row.productId());
            if (utility == null && (!priority || !operationalZone(row.zone()))) {
                rowErrors.add("Product is not present in the selected utility snapshot");
            }
            if (priority && priorityZone(row.zone()) && !evidence.containsKey(row.placementId())) {
                rowErrors.add("Placement is missing frozen priority evidence");
            }
            if (priority && (check == null || !check.legitimateHuim())) utility = null;
            for (String capacityError : capacityErrors) {
                if (capacityError.startsWith(row.zone() + " ")) rowErrors.add(capacityError);
            }
            errors.addAll(rowErrors);
            views.add(new PlacementView(row.productId(), row.recommendationId(), row.recommendationId(),
                    row.type() == null ? null : RecType.valueOf(row.type()), row.sku(), row.productName(),
                    row.zone(), row.blockNo(), row.position(), utility, rowErrors.isEmpty(), List.copyOf(rowErrors),
                    row.placementId(), check == null ? null : check.crossSellSourceAnchor(), evidence.get(row.placementId())));
        }
        BigDecimal score = BigDecimal.ZERO;
        for (Integer product : distinctProducts) {
            BigDecimal value = utilities.get(product);
            if (value != null) score = score.add(value);
        }
        BigDecimal equalSizeScore = null;
        Integer equalSizeCount = null;
        if (!priority && layout.role() == LayoutRole.B) {
            Long layoutAId = campaign.layoutAId();
            if (layoutAId != null) {
                List<Integer> prefix = LayoutRules.equalSizePrefix(
                        orderedProducts(repository.placements(layout.storeId(), layoutAId)), distinctProducts.size());
                BigDecimal sum = BigDecimal.ZERO;
                for (Integer product : prefix) {
                    BigDecimal value = utilities.get(product);
                    if (value != null) sum = sum.add(value);
                }
                equalSizeScore = sum.setScale(6, RoundingMode.HALF_UP);
                equalSizeCount = prefix.size();
            }
        }
        var huim = priority && layout.role() == LayoutRole.B ? FrozenHuimUtility.evaluate(rows.stream()
                .filter(row -> placementChecks.get(row.placementId()).legitimateHuim())
                .map(PlacementRow::productId).toList(), utilities) : null;
        BigDecimal weighted = priority ? huim == null ? null : huim.score() : score.setScale(6, RoundingMode.HALF_UP);
        return new LayoutView(layout.id(), layout.campaignId(), layout.snapshotId(), layout.role(),
                layout.status(), layout.version(), layout.name(), weighted,
                errors.isEmpty(), List.copyOf(errors), List.copyOf(views), layout.createdAt(), layout.updatedAt(),
                equalSizeScore, equalSizeCount,
                layout.snapshotId() == null ? null : priorityCoverage(distinctProducts,
                        repository.snapshotPriorityByProduct(layout.storeId(), layout.snapshotId())),
                distinctProducts.size(), rows.size(), distinctProducts.size(),
                huim == null ? null : huim.evaluatedProductCount(), huim == null ? null : huim.explanation(), campaign.source());
    }

    private static List<String> duplicateGroupErrors(List<PlacementBlock> blocks,
            Map<BlockKey, List<PlacementRow>> grouped, Map<Long, PlacementCheck> placementChecks) {
        var errors = new ArrayList<String>();
        var groups = new LayoutRules.RecommendationGroupIndex();
        for (PlacementBlock block : blocks) {
            var key = new BlockKey(block.zone(), block.blockNo());
            Integer anchor = "CROSS_SELL".equals(block.zone()) ? LayoutRules.sharedCrossSellAnchor(grouped.get(key)
                    .stream().map(row -> placementChecks.get(row.placementId()).crossSellSourceAnchor()).toList()) : null;
            String error = groups.findConflict(block.zone(), block.blockNo(), block.productIds(), anchor);
            if (error != null) errors.add(error);
        }
        return errors;
    }

    private Map<Long, PlacementCheck> checkPlacements(Jwt jwt, LayoutRow layout, List<PlacementRow> rows, boolean priority) {
        if ((!priority && layout.role() != LayoutRole.B) || rows.isEmpty()) return Map.of();
        List<Integer> productIds = rows.stream().map(PlacementRow::productId).distinct().toList();
        Map<Integer, ProductEligibilityV2> currentEligibility = priority ? Map.of() : productEligibility
                .checkForLayout(layout.storeId(), productIds).products().stream()
                .collect(java.util.stream.Collectors.toMap(ProductEligibilityV2::productId, item -> item));
        Map<Integer, AvailabilityRow> available = priority
                ? stock.availability(layout.storeId(), productIds, LocalDate.now(storeZone)) : Map.of();
        Set<Integer> stockPriorities = priority && rows.stream().anyMatch(row -> STOCK.equals(row.zone()))
                ? priorityRanking.rank(layout.storeId(), LocalDate.now(storeZone), PrioritySectionRanking.Mode.STOCK_ONLY)
                        .stock().stream().map(PrioritySectionRanking.StockRank::productId).collect(java.util.stream.Collectors.toSet())
                : Set.of();
        var sourceRecommendations = new HashMap<Long, RecView>();
        var missingRecommendations = new HashSet<Long>();
        var result = new HashMap<Long, PlacementCheck>();
        Long sourceRunId = repository.campaignSourceRun(layout.storeId(), layout.campaignId());
        Set<Long> sourcedByRun = sourceRunId == null ? Set.of() : repository.recommendationIdsSourcedByRun(layout.storeId(),
                sourceRunId, rows.stream().map(PlacementRow::recommendationId).filter(java.util.Objects::nonNull)
                        .collect(java.util.stream.Collectors.toSet()));
        for (PlacementRow row : rows) {
            var rowErrors = new LinkedHashSet<String>();
            Integer anchor = null;
            ProductEligibilityV2 live = currentEligibility.get(row.productId());
            if (priority) {
                if (!sellable(available.get(row.productId()))) {
                    rowErrors.add("Product is not currently sellable");
                } else if (STOCK.equals(row.zone()) && !stockPriorities.contains(row.productId())) {
                    rowErrors.add("Product is no longer on the Stock Priority list");
                }
            } else if (live == null || live.status() != EligibilityStatus.ELIGIBLE) {
                if (live == null || live.warnings().isEmpty()) {
                    rowErrors.add("Product is not currently eligible for Layout B");
                } else {
                    rowErrors.addAll(live.warnings());
                }
            }
            boolean genuine = false;
            if (row.recommendationId() != null) {
                long recommendationId = row.recommendationId();
                RecView source = sourceRecommendations.get(recommendationId);
                if (source == null && !missingRecommendations.contains(recommendationId)) {
                    try {
                        source = recommendations.get(jwt, recommendationId);
                        sourceRecommendations.put(recommendationId, source);
                    } catch (ApiException e) {
                        if (e.status() != 404) throw e;
                        missingRecommendations.add(recommendationId);
                    }
                }
                if (source == null) {
                    rowErrors.add("Source recommendation is no longer available");
                } else {
                    anchor = crossSellSourceAnchor(source);
                    if (priority && !rules.zone(source.type()).equals(row.zone())) {
                        rowErrors.add("Placement section does not match its source recommendation");
                    }
                    genuine = priority && layout.role() == LayoutRole.B && !operationalZone(row.zone())
                            && rules.zone(source.type()).equals(row.zone())
                            && layout.snapshotId() != null && source.snapshotId() == layout.snapshotId()
                            && source.reviewStatus() == ReviewStatus.APPROVED
                            && source.productIds().contains(row.productId()) && sourcedByRun.contains(recommendationId);
                    if (layout.snapshotId() == null || source.snapshotId() != layout.snapshotId()) {
                        rowErrors.add("Source recommendation belongs to another snapshot");
                    }
                    if (source.reviewStatus() != ReviewStatus.APPROVED) {
                        rowErrors.add("Source recommendation is not APPROVED");
                    }
                    if (!source.productIds().contains(row.productId())) {
                        rowErrors.add("Product is not part of its source recommendation");
                    }
                    if (sourceRunId != null && !sourcedByRun.contains(recommendationId)) {
                        rowErrors.add("Source recommendation does not come from this campaign's Analysis " + sourceRunId);
                    }
                }
            }
            result.put(row.placementId(), new PlacementCheck(List.copyOf(rowErrors), anchor, genuine));
        }
        return result;
    }

    private void validatePlacements(Jwt jwt, int store, int snapshotId, Long sourceRunId, List<PlacementRequest> placements) {
        var productIds = placements.stream().map(PlacementRequest::productId).distinct().toList();
        var blockProducts = new HashSet<String>();
        repository.requireProductsInStore(store, productIds);
        var utilities = repository.weightedUtilityByProduct(snapshotId);
        var positions = new HashSet<String>();
        var sourceRecommendations = new HashMap<Long, RecView>();
        Set<Long> sourcedByRun = sourceRunId == null ? Set.of() : repository.recommendationIdsSourcedByRun(store, sourceRunId,
                placements.stream().map(PlacementRequest::sourceRecommendationId).filter(java.util.Objects::nonNull)
                        .collect(java.util.stream.Collectors.toSet()));
        for (PlacementRequest placement : placements) {
            if (!rules.isEditableZone(placement.zone())) {
                throw new ApiException(400, "Unsupported Layout B zone: " + placement.zone());
            }
            if ("PROMOTION".equals(placement.zone()) && placement.sourceRecommendationId() != null) {
                throw new ApiException(400, "PROMOTION placements cannot have a source recommendation");
            }
            if (!blockProducts.add(placement.zone() + ":" + placement.blockNo() + ":" + placement.productId())) {
                throw new ApiException(400, "A product may appear only once in a block");
            }
            if (!positions.add(placement.zone() + ":" + placement.position())) {
                throw new ApiException(400, "A position may contain only one product in each zone");
            }
            if (!utilities.containsKey(placement.productId())) {
                throw new ApiException(400, "Product " + placement.productId()
                        + " is not present in the selected utility snapshot");
            }
            if (placement.sourceRecommendationId() != null) {
                RecView source = sourceRecommendations.computeIfAbsent(placement.sourceRecommendationId(),
                        id -> requireApprovedRecommendation(jwt, id, snapshotId));
                if (sourceRunId != null && !sourcedByRun.contains(placement.sourceRecommendationId())) {
                    throw notFromAnalysis(placement.sourceRecommendationId(), sourceRunId);
                }
                if (!source.productIds().contains(placement.productId())) {
                    throw new ApiException(409, "Product is not part of its source recommendation");
                }
            }
        }
        Map<Integer, ProductEligibilityV2> current = productEligibility.checkForLayout(store, productIds)
                .products().stream()
                .collect(java.util.stream.Collectors.toMap(ProductEligibilityV2::productId, item -> item));
        for (Integer productId : productIds) {
            ProductEligibilityV2 live = current.get(productId);
            if (live == null || live.status() != EligibilityStatus.ELIGIBLE) {
                String detail = live == null || live.warnings().isEmpty()
                        ? "not currently eligible" : String.join(", ", live.warnings());
                throw new ApiException(409, "Product " + productId + " is " + detail);
            }
        }
    }

    private static List<String> productValidationErrors(int productId, String status, boolean deleted,
            ProductEligibilityV2 current) {
        var errors = new LinkedHashSet<String>();
        if (deleted) errors.add("Product is deleted");
        if (!"ACTIVE".equals(status)) errors.add("Product is inactive");
        if (current == null || current.status() != EligibilityStatus.ELIGIBLE) {
            if (current == null || current.warnings().isEmpty()) {
                errors.add("Product " + productId + " is not currently eligible for Layout B");
            } else {
                errors.addAll(current.warnings());
            }
        }
        return List.copyOf(errors);
    }

    private static String validationMessage(LayoutView layout) {
        return "Layout " + layout.role() + " validation failed: " + String.join("; ", layout.validationErrors());
    }

    private List<PlacementBlock> recommendationBlocks(Jwt jwt, int store, int snapshotId, long sourceRunId,
            List<Long> recommendationIds) {
        if (recommendationIds == null) throw new ApiException(400, "recommendationIds is required");
        if (new HashSet<>(recommendationIds).size() != recommendationIds.size()) {
            throw new ApiException(400, "A recommendation may appear only once in a layout");
        }
        Set<Long> sourcedByRun = repository.recommendationIdsSourcedByRun(store, sourceRunId, recommendationIds);
        var result = new ArrayList<PlacementBlock>();
        var blockNumbers = new HashMap<String, Integer>();
        var positions = new HashMap<String, Integer>();
        var groups = new LayoutRules.RecommendationGroupIndex();
        for (Long recommendationId : recommendationIds) {
            RecView recommendation = requireConsumableRecommendation(jwt, recommendationId, snapshotId);
            if (!sourcedByRun.contains(recommendationId)) throw notFromAnalysis(recommendationId, sourceRunId);
            String zone = rules.zone(recommendation.type());
            int blockNo = blockNumbers.merge(zone, 1, Integer::sum);
            String error = groups.findConflict(zone, blockNo, recommendation.productIds(), crossSellSourceAnchor(recommendation));
            if (error != null) throw new ApiException(409, error);
            int startPosition = positions.getOrDefault(zone, 0) + 1;
            positions.put(zone, startPosition + recommendation.productIds().size() - 1);
            result.add(new PlacementBlock(recommendationId, recommendation.type(), recommendation.productIds(),
                    zone, blockNo, startPosition));
        }
        return List.copyOf(result);
    }

    private static Integer crossSellSourceAnchor(RecView source) {
        return source.type() == RecType.CROSS_SELL ? source.anchorProductId() : null;
    }

    private RecView requireConsumableRecommendation(Jwt jwt, long recommendationId, int snapshotId) {
        RecView current = recommendations.get(jwt, recommendationId);
        if (current.snapshotId() != snapshotId) throw new ApiException(409, "Recommendation must use this campaign's snapshot");
        if (current.reviewStatus() != ReviewStatus.APPROVED) throw new ApiException(409, "Recommendation must be APPROVED");
        if (!current.readyForConsumption()) throw new ApiException(409, "Recommendation is not currently readyForConsumption");
        return current;
    }

    private RecView requireApprovedRecommendation(Jwt jwt, long recommendationId, int snapshotId) {
        RecView current = recommendations.get(jwt, recommendationId);
        if (current.snapshotId() != snapshotId) throw new ApiException(409, "Recommendation must use this campaign's snapshot");
        if (current.reviewStatus() != ReviewStatus.APPROVED) throw new ApiException(409, "Recommendation must be APPROVED");
        return current;
    }

    private List<String> capacityErrors(List<PlacementRow> rows) {
        return capacities.current().violations(rows.stream()
                .map(row -> new LayoutCapacityPolicy.Placement(row.zone(), row.blockNo())).toList());
    }

    private void requireSelectedLayout(Jwt jwt, LayoutRow layout) {
        if (layout.status() != LayoutStatus.READY) throw new ApiException(409, "Selected layout is not READY");
        LayoutView current = layoutView(jwt, layout);
        if (!current.valid()) throw new ApiException(409, validationMessage(current));
        if (current.source() != null) {
            List<String> errors = capacityErrors(repository.placements(layout.storeId(), layout.id()));
            if (!errors.isEmpty()) throw new ApiException(409, String.join("; ", errors));
        }
    }

    private void requireCurrentReport(int store, CampaignRow campaign, long reportId) {
        if (repository.totalReportsInCampaign(store, campaign.id(), reportId) != 1) {
            throw new ApiException(404, "Campaign report not found");
        }
        long versionA = repository.reportLayoutVersion(store, reportId, requireLayoutId(campaign.layoutAId()), LayoutRole.A);
        long versionB = repository.reportLayoutVersion(store, reportId, requireLayoutId(campaign.layoutBId()), LayoutRole.B);
        if (versionA != repository.layout(store, campaign.layoutAId(), false).version()
                || versionB != repository.layout(store, campaign.layoutBId(), false).version()) {
            throw new ApiException(409, "Simulation report does not match the current A/B layout versions; run a new simulation");
        }
    }

    private CampaignReportView reportView(int store, ReportRow row) {
        List<ReportLayoutView> layouts = repository.reportLayouts(store, row.reportId()).stream()
                .map(this::metricView).toList();
        Object assumptions;
        try {
            assumptions = json.treeToValue(storedJson(row.assumptions()), Object.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored simulation assumptions are invalid JSON", e);
        }
        return new CampaignReportView(row.reportId(), row.campaignId(), row.snapshotId(), row.sourceMiningRunId(),
                row.createdBy(), row.rangeStart(), row.rangeEnd(), row.sourceNamespace(), row.datasetHash(), row.evaluationCount(),
                row.simulated(), row.algorithmVersion(), assumptions, layouts, row.createdAt());
    }

    private ReportLayoutView metricView(ReportLayoutRow row) {
        return new ReportLayoutView(row.layoutId(), row.layoutVersion(), row.role(),
                new MetricView(row.hitCount(), row.hitDenominator(),
                        ratio(BigDecimal.valueOf(row.hitCount()), BigDecimal.valueOf(row.hitDenominator()))),
                new MetricView(row.bundleCount(), row.bundleDenominator(),
                        ratio(BigDecimal.valueOf(row.bundleCount()), BigDecimal.valueOf(row.bundleDenominator()))),
                new UtilityMetricView(row.utilityNumerator(), row.utilityDenominator(),
                        ratio(row.utilityNumerator(), row.utilityDenominator())),
                row.priorityCoverage(), row.priorityCoverageDenominator());
    }

    private void saveInitialRevision(int store, long layoutId, int actor) {
        LayoutRow layout = repository.layout(store, layoutId, false);
        List<PlacementRow> placements = repository.placements(store, layoutId);
        repository.saveRevision(store, layoutId, layout.version(), placements, actor, hash(placements));
    }

    private CampaignView campaignView(CampaignRow row) {
        return campaignView(row, repository.unresolvedRejections(row.storeId(), List.of(row)).get(row.id()));
    }

    private CampaignView campaignView(CampaignRow row, CampaignRejectionView unresolvedRejection) {
        if (row.layoutAId() == null || (row.source() != CampaignSource.OPERATIONAL && row.layoutBId() == null)) {
            throw new IllegalStateException("Campaign layout pair was not initialized");
        }
        AnalysisRow analysis = row.sourceMiningRunId() == null ? null : repository.analysis(row.storeId(), row.sourceMiningRunId());
        return new CampaignView(row.id(), row.snapshotId(), row.sourceMiningRunId(),
                analysis == null ? null : analysisSummary(analysis), row.name(), row.status(), row.version(),
                row.layoutAId(), row.layoutBId(), row.selectedLayoutId(), row.decision(),
                row.decisionReportId(), row.createdAt(), row.publishedAt(), row.activatedAt(), row.endedAt(),
                repository.campaignReportIds(row.storeId(), row.id()), unresolvedRejection,
                row.source(), row.priorityMode(), row.priorityReferenceDate(), row.personalisation(), row.buyAgain());
    }

    private static CampaignSummary summary(CampaignRow row) {
        return new CampaignSummary(row.id(), row.snapshotId(), row.sourceMiningRunId(), row.name(), row.status(), row.version(),
                row.layoutAId(), row.layoutBId(), row.selectedLayoutId(), row.decision(), row.decisionReportId(),
                row.createdAt(), row.publishedAt(), row.activatedAt(), row.endedAt());
    }

    private static LayoutSummary summary(LayoutRow row) {
        return new LayoutSummary(row.id(), row.campaignId(), row.snapshotId(), row.role(), row.status(),
                row.version(), row.name(), row.createdAt(), row.updatedAt());
    }

    private static Map<BlockKey, List<PlacementRow>> groupPlacements(List<PlacementRow> rows) {
        var grouped = new LinkedHashMap<BlockKey, List<PlacementRow>>();
        for (PlacementRow row : rows) {
            grouped.computeIfAbsent(new BlockKey(row.zone(), row.blockNo()), ignored -> new ArrayList<>()).add(row);
        }
        return grouped;
    }

    private static List<PlacementBlock> baselineBlocks(List<Integer> productIds) {
        var blocks = new ArrayList<PlacementBlock>();
        for (int i = 0; i < productIds.size(); i++) {
            int position = i + 1;
            blocks.add(new PlacementBlock(1L, RecType.BANNER, List.of(productIds.get(i)),
                    "BASELINE", position, position));
        }
        return blocks;
    }

    private static List<Set<Integer>> bundleBlocks(List<PlacementRow> rows) {
        var groups = new LinkedHashMap<Integer, List<PlacementRow>>();
        for (PlacementRow row : rows) {
            if ("BUNDLE".equals(row.zone())) {
                groups.computeIfAbsent(row.blockNo(), ignored -> new ArrayList<>()).add(row);
            }
        }
        return groups.values().stream().map(rowsInBlock -> rowsInBlock.stream()
                .map(PlacementRow::productId).collect(java.util.stream.Collectors.toUnmodifiableSet())).toList();
    }

    /** Stored JSON column value; H2 returns a JSON string literal for text written with setString, MySQL returns the object. */
    private com.fasterxml.jackson.databind.JsonNode storedJson(String value) throws JsonProcessingException {
        var node = json.readTree(value);
        return node != null && node.isTextual() ? json.readTree(node.asText()) : node;
    }

    /** Distinct products in placement order (for A: frequency rank). */
    private static List<Integer> orderedProducts(List<PlacementRow> rows) {
        var result = new java.util.LinkedHashSet<Integer>();
        rows.forEach(row -> result.add(row.productId()));
        return List.copyOf(result);
    }

    /** K stored with an F07_BASELINE_V2 layout A; {@code null} for V1 baselines (no truncation) and for layout B. */
    private Integer baselineK(LayoutRow layout) {
        if (layout.role() != LayoutRole.A || layout.baselineParams() == null) return null;
        try {
            var params = storedJson(layout.baselineParams());
            return BASELINE_V2.equals(params.path("ruleVersion").asText()) && params.path("k").canConvertToInt()
                    ? params.path("k").asInt() : null;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored baseline parameters are invalid JSON", e);
        }
    }

    private static Set<Integer> productSet(List<PlacementRow> rows) {
        var result = new TreeSet<Integer>();
        rows.forEach(row -> result.add(row.productId()));
        return Set.copyOf(result);
    }

    private static List<Long> retainedPlacementIds(List<PlacementRow> current, List<PlacementRequest> requested) {
        var byId = new HashMap<Long, PlacementRow>();
        current.forEach(row -> byId.put(row.placementId(), row));
        var claimed = new HashSet<Long>();
        boolean legacyPayload = requested.stream().noneMatch(row -> row.placementId() != null);
        var result = new ArrayList<Long>(requested.size());
        for (PlacementRequest placement : requested) {
            Long id = placement.placementId();
            if (id != null) {
                PlacementRow old = byId.get(id);
                if (old == null) throw new ApiException(404, "Placement not found");
                if (!old.productId().equals(placement.productId()) || !claimed.add(id)) {
                    throw new ApiException(400, "Placement IDs must be unique and retain their product");
                }
            } else if (legacyPayload) {
                var matching = current.stream().filter(row -> row.productId().equals(placement.productId())
                        && !claimed.contains(row.placementId())).toList();
                id = matching.stream()
                        .filter(row -> row.zone().equals(placement.zone()) && row.blockNo() == placement.blockNo())
                        .map(PlacementRow::placementId).findFirst().orElse(null);
                if (id == null && matching.size() == 1
                        && requested.stream().filter(row -> row.productId().equals(placement.productId())).count() == 1) {
                    id = matching.get(0).placementId();
                }
                if (id != null) claimed.add(id);
            }
            result.add(id);
        }
        return result;
    }

    private static void requireB(LayoutRow layout) {
        if (layout.role() != LayoutRole.B) throw new ApiException(409, "Layout A is immutable and read-only");
    }

    private static String trimRejectionFeedback(String feedback) {
        int start = 0;
        int end = feedback.length();
        while (start < end && isFeedbackWhitespace(feedback.charAt(start))) start++;
        while (end > start && isFeedbackWhitespace(feedback.charAt(end - 1))) end--;
        return feedback.substring(start, end);
    }

    private static boolean isFeedbackWhitespace(char value) {
        return Character.isWhitespace(value) || Character.isSpaceChar(value) || value == '\uFEFF';
    }

    private static void requireDraft(CampaignRow campaign) {
        if (campaign.status() != CampaignStatus.DRAFT) throw new ApiException(409, "Layout changes require a DRAFT campaign");
    }

    private static void requireVersion(long current, Long expected, String message) {
        if (expected == null || expected != current) throw new ApiException(409, message);
    }

    private static long requireLayoutId(Long id) {
        if (id == null) throw new IllegalStateException("Campaign layout is missing");
        return id;
    }

    private static int actorId(Jwt jwt) {
        return Integer.parseInt(jwt.getSubject());
    }

    private static BigDecimal priorityCoverage(Set<Integer> products, Map<Integer, Boolean> priorities) {
        long count = 0;
        for (int productId : products) {
            Boolean priority = priorities.get(productId);
            if (priority == null) return null;
            if (priority) count++;
        }
        return ratio(BigDecimal.valueOf(count), BigDecimal.valueOf(products.size()));
    }

    private static BigDecimal ratio(BigDecimal numerator, BigDecimal denominator) {
        if (denominator == null || denominator.signum() == 0) return null;
        return numerator.divide(denominator, 6, RoundingMode.HALF_UP);
    }

    private String writeJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize layout baseline parameters", e);
        }
    }

    private String hash(Object value) {
        try {
            byte[] bytes = json.writeValueAsBytes(value);
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize immutable layout revision", e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required for layout revision provenance", e);
        }
    }

    private static void pagination(int page, int pageSize) {
        if (page < 0 || pageSize < 1 || pageSize > PAGE_MAX) {
            throw new ApiException(400, "page must be >=0 and pageSize in 1..100");
        }
    }
}
