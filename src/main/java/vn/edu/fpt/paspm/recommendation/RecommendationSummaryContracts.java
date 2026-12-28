package vn.edu.fpt.paspm.recommendation;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.RecType;

/** What one mining run produced. A null value means "Not available": it was not recorded and is never calculated afterwards. */
public final class RecommendationSummaryContracts {
    private RecommendationSummaryContracts() {}
    public enum GenerationState { NOT_GENERATED, UP_TO_DATE, RULES_CHANGED }
    public record RecSkipReason(@Schema(description="Reason code; see docs/api/F06_RECOMMENDATION_API.md") String reason,
        @Schema(description="Mined groups with at least one check skipped for this reason") int groups,
        @Schema(description="Checks skipped for this reason; CROSS_SELL checks a group once per main product") int checks) {}
    public record RecGenerationInfo(Instant generatedAt,long policyVersion,String ruleVersion) {}
    public record RecTypeSummary(RecType type,
        @Schema(types={"integer","null"},description="Created by the last generation of this type") Integer created,
        @Schema(types={"integer","null"},description="Existing recommendations the last generation of this type found again") Integer reused,
        @Schema(types={"integer","null"},description="Mined groups that gave no recommendation of this type") Integer skippedGroups,
        @Schema(types={"integer","null"}) Integer skippedChecks,
        @Schema(types={"array","null"}) List<RecSkipReason> skipReasons,
        @Schema(description="Groups whose latest review approved them") int approved,int rejected,int pending,
        @Schema(description="Pending groups left out of the default review list") int hiddenPending,
        @Schema(types={"number","null"},description="approved / (approved + rejected); null before the first review") BigDecimal approvalRate) {}
    public record RecRunSummary(long miningRunId,int snapshotId,int minedGroups,
        @Schema(description="Mined groups with at least one recommendation other than BANNER; each group counts once") int usedGroups,GenerationState generationState,
        @Schema(types={"object","null"}) RecGenerationInfo lastGeneration,List<RecTypeSummary> types) {}
}
