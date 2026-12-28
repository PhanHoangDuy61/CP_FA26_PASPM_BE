package vn.edu.fpt.paspm.recommendation;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import vn.edu.fpt.paspm.common.StrictIntegerDeserializer;

import vn.edu.fpt.paspm.recommendation.RecommendationVersionedContracts.EligibilityEvidence;

public final class RecommendationContracts {
    private RecommendationContracts() {}
    public enum RecType { BUNDLE, CROSS_SELL, FBT, BANNER }
    public enum ReviewStatus { PENDING_REVIEW, APPROVED, REJECTED }
    public enum EligibilityStatus { ELIGIBLE, NEEDS_RECHECK, INELIGIBLE }
    @Schema(additionalProperties=Schema.AdditionalPropertiesValue.FALSE)
    public record RecGenerateRequest(@NotNull @Positive @JsonDeserialize(using=StrictLong.class) Long miningRunId,
        @NotEmpty @Size(max=4) List<@NotNull RecType> types) {
        @JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("Unknown field");}
    }
    @Schema(additionalProperties=Schema.AdditionalPropertiesValue.FALSE)
    public record RecReviewRequest(@NotNull @Positive @JsonDeserialize(using=StrictLong.class) Long expectedVersion,
        @Size(max=1000) @Pattern(regexp="(?s).*\\S.*")
        @Schema(types={"string","null"},description="Optional review note; when supplied, it must contain a non-whitespace character") String reason) {
        @JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("Unknown field");}
    }
    @Schema(additionalProperties=Schema.AdditionalPropertiesValue.FALSE)
    public record RecPolicyRequest(@NotNull @Positive @JsonDeserialize(using=StrictLong.class) Long expectedVersion,
        @NotNull @Min(2) @Max(256) @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer maxBundleSize,
        @NotNull @Min(1) @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer minSupportCount,
        @NotNull @DecimalMin("0") @DecimalMax("1") @Digits(integer=1,fraction=6) BigDecimal minSupportRatio,
        @NotNull @DecimalMin("0") @DecimalMax("1") @Digits(integer=1,fraction=6) BigDecimal minConfidence,
        @NotNull @Min(1) @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer minimumSellableQuantity,
        @Min(1) @Max(2000) @JsonDeserialize(using=StrictIntegerDeserializer.class)
        @Schema(types={"integer","null"},description="Optional; the present value is kept when it is missing") Integer bannerTopN) {
        @JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("Unknown field");}
    }
    public record RecPolicy(long version,int maxBundleSize,int minSupportCount,BigDecimal minSupportRatio,
        BigDecimal minConfidence,int minimumSellableQuantity,String ruleVersion,
        @Schema(types={"integer","null"},description="BANNER keeps the first N groups of a run by frozen weighted utility; null on a policy stored before F06_RULES_V2") Integer bannerTopN) {}
    public record RecProductEligibility(int productId,String productStatus,long sellableQuantity,EligibilityStatus status,
        @Schema(types={"number","null"}) BigDecimal expiryPriorityScore,String expiryStatus,int expiryPushDays,List<String> warnings) {}
    public record RecEligibility(EligibilityStatus status,List<RecProductEligibility> products,Instant checkedAt,
        LocalDate asOfDate,String timeZone,List<String> warnings,String fingerprint) implements EligibilityEvidence {}
    public record RecSource(long runId,long patternId,long requestId,int snapshotId,String algorithm,String libraryVersion,
        String conversionVersion,String inputHash,String sourceHash,String matrixHash,String minUtilMode,BigDecimal minUtilValue,
        int minUtilSpmf,BigDecimal effectiveMinUtility,BigDecimal patternUtility,LocalDate analysisDate) {}
    public record RecSkipped(long patternId,RecType type,@Schema(types={"integer","null"}) Integer anchorProductId,String reason) {}
    public record RecGenerationResult(long miningRunId,int snapshotId,long policyVersion,String ruleVersion,int createdCount,
        int reusedCount,List<Long> recommendationIds,List<RecSkipped> skipped) {}
    public record RecReview(ReviewStatus oldStatus,ReviewStatus newStatus,int reviewedBy,Instant reviewedAt,
        @Schema(types={"string","null"}) String reason,
        long resultingVersion,@Schema(oneOf={RecEligibility.class,RecommendationVersionedContracts.EligibilityV2.class}) EligibilityEvidence eligibilityCheck) {}
    public record EndedSeason(int seasonId,String name,java.time.LocalDate endDate) {}
    public enum RecLabel { HYBRID, BEHAVIOR, BUSINESS, VALUE_ONLY }
    /** ALL is the default. DEFAULT leaves out pending recommendations that do not meet the present rules; HIDDEN shows only those. */
    public enum RecVisibility { ALL, DEFAULT, HIDDEN }
    @Schema(description="Two products of the group and how often they were bought together compared with chance (1 = chance)")
    public record RecPairLift(int productA,int productB,int togetherCount,BigDecimal lift) {}
    @Schema(description="Counts from the frozen baskets of the recommendation's own snapshot. Ratios have six decimals; rules use the counts.")
    public record RecMetrics(int totalTransactions,int supportCount,BigDecimal supportRatio,
        @Schema(types={"integer","null"},description="CROSS_SELL: baskets with the main product") Integer anchorSupportCount,
        @Schema(types={"integer","null"},description="CROSS_SELL: baskets with all the other products") Integer restSupportCount,
        @Schema(description="Baskets with at least one product of the group") int anySupportCount,
        @Schema(types={"number","null"},description="CROSS_SELL only") BigDecimal confidence,
        @Schema(types={"number","null"},description="CROSS_SELL only: main product compared with the rest") BigDecimal lift,
        @Schema(description="Baskets with all products / baskets with at least one. Shown only, never a rule") BigDecimal bond,
        @Schema(types={"object","null"},description="Null for a one-product group") RecPairLift lowestPairLift,
        boolean coPurchaseEvidence,boolean priority,@Schema(description="Products with a frozen weight above 1") List<Integer> priorityProductIds,
        @Schema(description="Position of the group in its run by frozen weighted utility") int utilityRank,int runGroupCount) {}
    /** Why a frozen weight is above 1. */
    public enum RecPriorityReason { EXPIRY, STOCK, SEASON }
    @Schema(description="One product of the group as its own snapshot froze it. A value the snapshot did not record is null (Not available)")
    public record RecProductPriority(int productId,@Schema(types={"string","null"},description="Present product name") String name,
        @Schema(types={"number","null"},description="Frozen W; a priority product has more than 1") BigDecimal weight,
        @Schema(types={"string","null"}) vn.edu.fpt.paspm.utility.UtilityContracts.PrioritySource prioritySource,
        @Schema(types={"number","null"},description="Frozen U: expiry risk or stock priority") BigDecimal priorityValue,
        @Schema(types={"number","null"},description="Frozen M; 0 when no season applied") BigDecimal seasonWeight,
        @Schema(types={"string","null"},description="Frozen name of the season that gave M") String seasonName,
        @Schema(types={"array","null"},description="Every part that raised W; empty for a product without priority, null when the snapshot does not tell") List<RecPriorityReason> reasons) {}
    @Schema(description="Label and metrics are stored. The sentences, the warning and the products are built from them and from the frozen snapshot at every read")
    public record RecAnalysis(RecLabel label,RecMetrics metrics,@Schema(description="Plain sentences with the real numbers") List<String> summary,
        @Schema(types={"string","null"},description="Set for fewer than 5 baskets (team default, DEC-20261228-19). Advice only: no rule or label uses it") String warning,
        @Schema(description="One entry for each product of the group") List<RecProductPriority> products) {}
    @Schema(description="Another copy of the same group whose later review counts")
    public record RecGroupDecision(long recommendationId,ReviewStatus reviewStatus,Instant reviewedAt) {}
    public record RecRuleCheck(@Schema(description="Made with an earlier rule version or an earlier Store policy") boolean createdUnderOlderRules,
        @Schema(types={"string","null"},description="First present rule the group does not meet; null when it meets them or cannot be checked") String unmetReason,
        @Schema(types={"object","null"}) RecGroupDecision decidedBy,
        @Schema(description="Pending, and either below the present rules or already decided through another copy") boolean hiddenByDefault) {}
    public record RecView(long recommendationId,int storeId,int snapshotId,RecType type,List<Integer> productIds,
        @Schema(types={"integer","null"}) Integer anchorProductId,BigDecimal utility,ReviewStatus reviewStatus,long version,
        String ruleVersion,RecPolicy policy,TransactionEvidence.Evidence evidence,@Schema(oneOf={RecEligibility.class,RecommendationVersionedContracts.EligibilityV2.class}) EligibilityEvidence generationEligibility,
        RecommendationVersionedContracts.EligibilityV2 currentEligibility,
        @Schema(description="Current fingerprint differs from the frozen one. True once for every recommendation created before W2 (fingerprint format changed)") boolean inventoryChanged,boolean readyForConsumption,List<RecSource> sources,
        List<String> explanation,List<RecReview> reviewHistory,@Schema(types={"integer","null"}) Integer reviewedBy,
        @Schema(types={"string","null"},format="date-time") Instant reviewedAt,@Schema(types={"string","null"}) String reviewReason,
        Instant createdAt,@Schema(types={"integer","null"}) Integer rank,boolean seasonEnded,List<EndedSeason> endedSeasons,
        @Schema(types={"object","null"},description="Null means Not available: the frozen source is missing or failed its check") RecAnalysis analysis,
        RecRuleCheck ruleCheck) {}
    public record RecPage(List<RecView> items,int page,int pageSize,long totalElements,String ordering,
        @Schema(types={"integer","null"},description="With miningRunId: pending recommendations hidden from the default list, for the same type and status filters") Integer hiddenCount) {}
    public static class StrictLong extends JsonDeserializer<Long> {
        @Override public Long deserialize(JsonParser parser,DeserializationContext context)throws IOException {
            if(!parser.hasToken(JsonToken.VALUE_NUMBER_INT))return (Long)context.handleUnexpectedToken(Long.class,parser);
            return parser.getLongValue();
        }
    }
}
