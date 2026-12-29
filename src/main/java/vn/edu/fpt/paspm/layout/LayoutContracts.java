package vn.edu.fpt.paspm.layout;

import vn.edu.fpt.paspm.common.StrictBooleanDeserializer;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.TreeMap;
import vn.edu.fpt.paspm.common.StrictIntegerDeserializer;
import vn.edu.fpt.paspm.common.StrictLongDeserializer;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.RecType;

public final class LayoutContracts {
    private LayoutContracts() {}

    public enum LayoutRole { A, B }
    public enum LayoutStatus { DRAFT, READY, ARCHIVED }
    public enum CampaignStatus { DRAFT, PUBLISHED, ACTIVE, ENDED }
    public enum CampaignDecision { KEEP_A, CHOOSE_B }

    public enum CampaignSource { OPERATIONAL, ANALYSIS }

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record CreatePriorityCampaignRequest(
            @NotBlank @Size(max = 150) String name,
            @NotNull CampaignSource source,
            @NotNull PrioritySectionRanking.Mode priorityMode,
            @Positive @JsonDeserialize(using = StrictLongDeserializer.class) Long miningRunId,
            @Size(max = 100) List<@NotNull @Positive Long> recommendationIds) {}

    public record PriorityPlacementEvidence(String source, String policyVersion, LocalDate referenceDate,
            int rankingPosition, List<PrioritySectionRanking.BatchEvidence> batches,
            List<PrioritySectionRanking.SeasonEvidence> seasons,
            @JsonInclude(JsonInclude.Include.NON_NULL) @Schema(description = "STOCK only: the stock priority when the product was added")
            BigDecimal stockPriority,
            @JsonInclude(JsonInclude.Include.NON_NULL) @Schema(description = "STOCK only: the sellable units when the product was added")
            Long sellableQuantity) {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record CreateCampaignRequest(
            @NotBlank @Size(max = 150) String name,
            @Schema(types = {"integer", "null"}, description = "The COMPLETED Analysis (mining run id, the id F06 generation uses) the campaign is created from. Required for every new campaign: a missing value is 400 MINING_RUN_REQUIRED. DEC-20261130-04.")
            @Positive @JsonDeserialize(using = StrictLongDeserializer.class) Long miningRunId,
            @Schema(types = {"integer", "null"}, description = "Optional. The Snapshot is resolved from the Analysis; when sent it must equal it, otherwise 400 ANALYSIS_SNAPSHOT_MISMATCH.")
            @Positive @JsonDeserialize(using = StrictIntegerDeserializer.class) Integer snapshotId,
            @NotNull @Size(max = 100) List<@NotNull @Positive Long> recommendationIds) {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record SavePlacementsRequest(
            @NotNull @Positive Long expectedVersion,
            @NotNull List<@NotNull @Valid PlacementRequest> placements) {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record PlacementRequest(
            @NotNull @Positive @JsonDeserialize(using = StrictIntegerDeserializer.class) Integer productId,
            @Schema(allowableValues = {"EXPIRY", "SEASONAL", "STOCK", "BANNER", "BUNDLE", "CROSS_SELL", "FBT", "PROMOTION"})
            @NotBlank String zone,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") @Positive int blockNo,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1") @Positive int position,
            @Schema(types = {"integer", "null"}, description = "F06 source recommendation; null means manually added")
            @Positive Long sourceRecommendationId,
            @Schema(types = {"integer", "null"}, description = "Existing occurrence from this layout; omit when adding a placement")
            @Positive Long placementId) {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record TransitionRequest(@NotNull @Positive Long expectedVersion,
            @Schema(description = "Required as true by a Store Admin when activation would set a promotion below cost")
            Boolean confirmBelowCost) {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record RejectCampaignRequest(
            @NotNull @Positive @JsonDeserialize(using = StrictLongDeserializer.class) Long expectedVersion,
            @NotNull @JsonDeserialize(using = FeedbackDeserializer.class)
            @Schema(description = "Mandatory feedback of 5 to 1,000 characters after trimming")
            String feedback) {}

    public static class FeedbackDeserializer extends JsonDeserializer<String> {
        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return (String) context.handleUnexpectedToken(String.class, parser);
            }
            return parser.getText();
        }
    }

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record DecisionRequest(
            @NotNull @Positive Long expectedVersion,
            @NotNull CampaignDecision decision,
            @Positive Long reportId) {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record SimulationRequest(
            @NotNull @Positive Long expectedCampaignVersion,
            @NotNull @Positive Long expectedLayoutAVersion,
            @NotNull @Positive Long expectedLayoutBVersion,
            @NotNull LocalDate rangeStart,
            @NotNull LocalDate rangeEnd) {}

    public record Page<T>(List<T> items, int page, int pageSize, long totalElements) {}

    public record LayoutSummary(long layoutId, long campaignId, Integer snapshotId, LayoutRole role,
            LayoutStatus status, long version, String name, Instant createdAt, Instant updatedAt) {}

    public record PlacementView(Integer productId,
            @Schema(types = {"integer", "null"}, deprecated = true,
                    description = "Legacy alias of sourceRecommendationId; null means manually added")
            Long recommendationId,
            @Schema(types = {"integer", "null"}, description = "F06 source recommendation; null means manually added")
            Long sourceRecommendationId, RecType recommendationType,
            String sku, String productName, String zone, int blockNo, int position,
            BigDecimal snapshotWeightedUtility, boolean valid, List<String> validationErrors,
            @Schema(description = "Stable saved placement occurrence ID") long placementId,
            @Schema(types = {"integer", "null"}, description = "Anchor of this placement's CROSS_SELL source recommendation; null for manual or other source types.")
            Integer anchorProductId, PriorityPlacementEvidence priorityEvidence) {}

    public record LayoutView(long layoutId, long campaignId, Integer snapshotId, LayoutRole role,
            LayoutStatus status, long version, String name, BigDecimal weightedUtilityScore,
            boolean valid, List<String> validationErrors, List<PlacementView> placements,
            Instant createdAt, Instant updatedAt,
            @Schema(types = {"number", "null"}, description = "Layout B only (DEC-20261119-06): weighted utility score of the first N products of baseline A, N = distinct products in this B (all of A when N > |A|). Difference vs A for F07 = weightedUtilityScore - equalSizeBaselineScore. Null for layout A.")
            BigDecimal equalSizeBaselineScore,
            @Schema(types = {"integer", "null"}, description = "Layout B only: number of A products in that prefix, min(N, |A|). Null for layout A.")
            Integer equalSizeProductCount,
            @Schema(types = {"number", "null"}, description = "Share of distinct displayed products with frozen snapshot W > 1, rounded to six decimals. Null for an empty layout or unavailable frozen weight.")
            BigDecimal priorityCoverage,
            @Schema(description = "Number of distinct displayed products, including zero for an empty layout")
            int priorityCoverageDenominator,
            int placementCount, int distinctProductCount, Integer evaluatedHuimProductCount, String weightedUtilityExplanation, CampaignSource source) {
        @com.fasterxml.jackson.annotation.JsonProperty("sections")
        @Schema(accessMode = Schema.AccessMode.READ_ONLY)
        public List<LayoutSection> sections() {
            var zones = new java.util.LinkedHashMap<String, TreeMap<Integer, List<PlacementView>>>();
            for (String zone : List.of("BASELINE", "EXPIRY", "SEASONAL", "STOCK", "BANNER", "BUNDLE",
                    "CROSS_SELL", "FBT", "PROMOTION")) {
                zones.put(zone, new TreeMap<>());
            }
            for (var placement : placements) {
                if (role == LayoutRole.A && ("BUNDLE".equals(placement.zone()) || "FBT".equals(placement.zone()))) {
                    continue;
                }
                zones.computeIfAbsent(placement.zone(), zone -> new TreeMap<>())
                        .computeIfAbsent(placement.blockNo(), number -> new java.util.ArrayList<>()).add(placement);
            }
            return zones.entrySet().stream().map(zone -> new LayoutSection(zone.getKey(),
                    zone.getValue().entrySet().stream().map(block -> new LayoutBlock(block.getKey(),
                            block.getValue().stream().sorted(java.util.Comparator.comparingInt(PlacementView::position))
                                    .toList())).toList())).toList();
        }
    }

    public record LayoutSection(String zone, List<LayoutBlock> blocks) {}
    public record LayoutBlock(int blockNo, List<PlacementView> products) {}

    public record RecommendationOption(long recommendationId, int snapshotId, RecType type,
            List<Integer> productIds, BigDecimal utility, long version,
            @Schema(types = {"integer", "null"}, description = "Frozen F06 anchor for a CROSS_SELL recommendation; null for other types.")
            Integer anchorProductId) {}

    public record SnapshotProductOption(int productId, String sku, String productName, String productStatus,
            boolean deleted, long sellableQuantity, BigDecimal snapshotWeightedUtility,
            boolean eligible, List<String> validationErrors) {}

    public record ZonePolicy(String zone, RecType recommendationType, Integer maxBlocks, Integer maxProducts) {}

    public record LayoutPolicyView(String utilityScoreLabel, String utilityScoreDefinition,
            String capacityPolicy, List<ZonePolicy> zones, LayoutCapacityPolicy.View phase3Capacity) {}

    @Schema(description = "The Analysis (COMPLETED mining run) a campaign was created from, with the frozen facts the planner needs to recognise it.")
    public record AnalysisSummary(long miningRunId, long requestId, int snapshotId, String minUtilMode,
            BigDecimal minUtilValue, @Schema(types = {"string", "null"}, format = "date-time") Instant completedAt,
            LocalDate snapshotRangeStart, LocalDate snapshotRangeEnd) {}

    @Schema(description = "One selectable Analysis: a COMPLETED mining run of the Store whose Snapshot is READY.")
    public record AnalysisOption(long miningRunId, long requestId, int snapshotId, String minUtilMode,
            BigDecimal minUtilValue, @Schema(types = {"string", "null"}, format = "date-time") Instant completedAt,
            LocalDate snapshotRangeStart, LocalDate snapshotRangeEnd,
            @Schema(description = "APPROVED recommendations sourced from this run. Eligibility is not re-checked here; use the options list for that.")
            int approvedRecommendationCount) {}

    public record CampaignSummary(long campaignId, Integer snapshotId,
            @Schema(types = {"integer", "null"}, description = "Source Analysis; null for a legacy campaign created before DEC-20261130-04 (label it Legacy: no Analysis source).")
            Long miningRunId, String name, CampaignStatus status,
            long version, Long layoutAId, Long layoutBId, Long selectedLayoutId,
            CampaignDecision decision, Long decisionReportId, Instant createdAt, Instant publishedAt, Instant activatedAt,
            Instant endedAt) {}

    public record CampaignRejectionView(long historyId, long campaignId,
            @Schema(description = "Campaign version at the time of rejection, before returning to DRAFT")
            long campaignVersion, long layoutId,
            @Schema(description = "Version of the immutable selected layout revision")
            long layoutVersion, int actorId, @Schema(allowableValues = "STORE_ADMIN") String actorRole,
            String feedback, CampaignStatus previousStatus, CampaignStatus newStatus, Instant occurredAt) {}

    public record PersonalisationRequest(@NotNull @Positive Long expectedVersion,
            @NotNull @JsonDeserialize(using = StrictBooleanDeserializer.class)
            Boolean personalisation,
            @JsonDeserialize(using = StrictBooleanDeserializer.class)
            Boolean buyAgain) {}

    public record CampaignView(long campaignId, Integer snapshotId,
            @Schema(types = {"integer", "null"}, description = "Source Analysis; null for a legacy campaign created before DEC-20261130-04 (label it Legacy: no Analysis source).")
            Long miningRunId,
            @Schema(description = "Summary of the source Analysis; null for a legacy campaign.", nullable = true)
            AnalysisSummary analysis, String name, CampaignStatus status,
            long version, long layoutAId, Long layoutBId, Long selectedLayoutId,
            CampaignDecision decision, Long decisionReportId, Instant createdAt, Instant publishedAt, Instant activatedAt,
            Instant endedAt, List<Long> reportIds,
            @Schema(types = {"object", "null"}, description = "Latest unresolved Store Admin rejection of this draft. Null after publication or if the last return to draft was a withdrawal.")
            CampaignRejectionView unresolvedRejection, CampaignSource source,
            PrioritySectionRanking.Mode priorityMode, LocalDate priorityReferenceDate,
            boolean personalisation, boolean buyAgain) {}

    public record MetricView(int numerator, int denominator, BigDecimal rate) {}

    public record UtilityMetricView(BigDecimal numerator, BigDecimal denominator, BigDecimal rate) {}

    public record ReportLayoutView(long layoutId, long layoutVersion, LayoutRole role,
            MetricView hitRate, MetricView bundleConversion, UtilityMetricView capturedUtility,
            @Schema(types = {"number", "null"}, description = "Distinct priority products divided by actual displayed product count on this comparison side. Uses frozen W > 1. Null when unavailable or on historical reports without the metric.")
            BigDecimal priorityCoverage,
            @Schema(types = {"integer", "null"}, description = "Actual distinct displayed product count on this comparison side. Null on historical reports without the metric.")
            Integer priorityCoverageDenominator) {}

    public record CampaignReportView(long reportId, long campaignId, int snapshotId,
            @Schema(types = {"integer", "null"}, description = "Source Analysis of the campaign; null for a legacy campaign.")
            Long miningRunId, int createdBy,
            LocalDate rangeStart, LocalDate rangeEnd, String sourceNamespace, String datasetHash,
            int evaluationCount, boolean simulated, String algorithmVersion, Object assumptions,
            List<ReportLayoutView> layouts, Instant createdAt) {}

    public record ActiveLayoutView(boolean defaultLayout, CampaignSummary campaign, LayoutView layout) {}

    public record PlacementBlock(@NotNull @Positive Long recommendationId,
            @NotNull RecType type, @NotEmpty List<@NotNull @Positive Integer> productIds,
            @NotNull String zone, @Positive int blockNo, @Positive int startPosition) {}
}
