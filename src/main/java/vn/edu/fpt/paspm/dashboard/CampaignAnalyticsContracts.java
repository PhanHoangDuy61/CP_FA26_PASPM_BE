package vn.edu.fpt.paspm.dashboard;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class CampaignAnalyticsContracts {
    private CampaignAnalyticsContracts() {}

    public enum Coverage { COMPLETE, PARTIAL, UNAVAILABLE }

    public enum RecommendationType { BANNER, BUNDLE, CROSS_SELL, FBT }

    public record ActivationInterval(Instant startAt,
            @Schema(types = {"string", "null"}, format = "date-time") Instant endAt,
            @Schema(types = {"integer", "null"}, format = "int64") Long layoutId) {}

    public record InteractionBreakdown(RecommendationType blockType, long clicks, long addToCartClicks) {}

    public record CampaignAnalytics(long campaignId, String name, String status,
            @Schema(types = {"integer", "null"}, format = "int64") Long selectedLayoutId,
            String timeZone, List<ActivationInterval> intervals,
            Coverage historyCoverage, Coverage revenueCoverage, Coverage interactionCoverage,
            @Schema(types = {"number", "null"}) BigDecimal storeRevenue,
            @Schema(types = {"integer", "null"}, format = "int64") Long completedPaidOrders,
            @Schema(types = {"integer", "null"}, format = "int64") Long totalClicks,
            @Schema(types = {"integer", "null"}, format = "int64") Long totalAddToCartClicks,
            List<CampaignRevenue.DailyRevenue> dailyRevenue, List<InteractionBreakdown> interactionBreakdown) {}
}
