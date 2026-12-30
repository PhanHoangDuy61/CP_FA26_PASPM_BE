package vn.edu.fpt.paspm.dashboard;

import java.time.Instant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.fpt.paspm.catalog.CatalogAccess;
import vn.edu.fpt.paspm.layout.LayoutCampaignRepository;
import vn.edu.fpt.paspm.utility.UtilityTimeZone;

import static vn.edu.fpt.paspm.dashboard.CampaignAnalyticsContracts.*;

@Service
class CampaignAnalyticsService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final CatalogAccess access;
    private final LayoutCampaignRepository campaigns;
    private final UtilityTimeZone timeZone;
    private final CampaignRevenue revenue;

    CampaignAnalyticsService(JdbcTemplate jdbc, ObjectMapper json, CatalogAccess access,
            LayoutCampaignRepository campaigns, UtilityTimeZone timeZone, CampaignRevenue revenue) {
        this.jdbc = jdbc;
        this.json = json;
        this.access = access;
        this.campaigns = campaigns;
        this.timeZone = timeZone;
        this.revenue = revenue;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CampaignAnalytics analytics(Jwt jwt, long campaignId) {
        int storeId = access.currentStoreId(jwt);
        var campaign = campaigns.campaign(storeId, campaignId, false);
        Instant now = jdbc.queryForObject("SELECT CURRENT_TIMESTAMP(6)", java.sql.Timestamp.class).toInstant();
        var timeline = CampaignTimeline.reconstruct(campaign.status().name(), jdbc.query("""
                SELECT old_status,new_status,occurred_at,validation_result FROM campaign_history
                WHERE store_id=? AND campaign_id=? AND (old_status='ACTIVE' OR new_status='ACTIVE')
                ORDER BY history_id
                """, (rs, row) -> new CampaignTimeline.Transition(rs.getString(1), rs.getString(2),
                        rs.getTimestamp(3).toInstant(), layoutId(rs.getString(4))), storeId, campaignId), now);

        Coverage financialCoverage = coverageSince(timeline, migrationTime("34"), now);
        var amounts = financialCoverage == Coverage.COMPLETE
                ? revenue.summarize(storeId, timeline.intervals().stream()
                        .map(interval -> new CampaignRevenue.Window(interval.startAt(), interval.endAt())).toList(), now, timeZone.zone())
                : null;
        if (amounts != null && !amounts.complete()) financialCoverage = Coverage.UNAVAILABLE;
        var interactions = interactions(storeId, campaignId);
        Coverage interactionCoverage = interactionCoverage(timeline, interactions, now);
        return new CampaignAnalytics(campaignId, campaign.name(), campaign.status().name(), campaign.selectedLayoutId(),
                timeZone.id(), timeline.intervals(), timeline.coverage(), financialCoverage, interactionCoverage,
                financialCoverage == Coverage.COMPLETE ? amounts.storeRevenue() : null,
                financialCoverage == Coverage.COMPLETE ? amounts.completedPaidOrders() : null,
                interactionCoverage == Coverage.UNAVAILABLE ? null : interactions.stream().mapToLong(InteractionBreakdown::clicks).sum(),
                interactionCoverage == Coverage.UNAVAILABLE ? null : interactions.stream().mapToLong(InteractionBreakdown::addToCartClicks).sum(),
                financialCoverage == Coverage.COMPLETE ? amounts.dailyRevenue() : List.of(),
                interactionCoverage == Coverage.UNAVAILABLE ? List.of() : interactions,
                suggestions(storeId, campaignId, campaign.personalisation() || "ACTIVE".equals(campaign.status().name())));
    }

    private List<SuggestionBreakdown> suggestions(int store, long campaign, boolean available) {
        var totals = new EnumMap<SuggestionSection, SuggestionBreakdown>(SuggestionSection.class);
        jdbc.query("""
                SELECT block_type, SUM(CASE WHEN event_type='CLICK' THEN 1 ELSE 0 END),
                    SUM(CASE WHEN event_type='ADD_TO_CART_CLICK' THEN 1 ELSE 0 END)
                FROM storefront_event WHERE store_id=? AND campaign_id=?
                  AND block_type IN ('FOR_YOU','BUY_AGAIN') GROUP BY block_type
                """, rs -> {
            var section = SuggestionSection.valueOf(rs.getString(1));
            totals.put(section, new SuggestionBreakdown(section, rs.getLong(2), rs.getLong(3)));
        }, store, campaign);
        if (!available && totals.isEmpty()) return null;
        return Arrays.stream(SuggestionSection.values()).map(section ->
                totals.getOrDefault(section, new SuggestionBreakdown(section, 0, 0))).toList();
    }

    private List<InteractionBreakdown> interactions(int storeId, long campaignId) {
        var totals = new EnumMap<RecommendationType, InteractionBreakdown>(RecommendationType.class);
        jdbc.query("""
                SELECT block_type,
                    SUM(CASE WHEN event_type='CLICK' THEN 1 ELSE 0 END) AS clicks,
                    SUM(CASE WHEN event_type='ADD_TO_CART_CLICK' THEN 1 ELSE 0 END) AS add_clicks
                FROM storefront_event
                WHERE store_id=? AND campaign_id=? AND event_type IN ('CLICK','ADD_TO_CART_CLICK')
                  AND block_type IN ('BANNER','BUNDLE','CROSS_SELL','FBT')
                GROUP BY block_type
                """, rs -> {
            var type = RecommendationType.valueOf(rs.getString("block_type"));
            totals.put(type, new InteractionBreakdown(type, rs.getLong("clicks"), rs.getLong("add_clicks")));
        }, storeId, campaignId);
        return Arrays.stream(RecommendationType.values()).map(type ->
                totals.getOrDefault(type, new InteractionBreakdown(type, 0, 0))).toList();
    }

    private Coverage interactionCoverage(CampaignTimeline.Result timeline, List<InteractionBreakdown> interactions, Instant now) {
        boolean observed = interactions.stream().anyMatch(row -> row.clicks() > 0 || row.addToCartClicks() > 0);
        Coverage covered = coverageSince(timeline, migrationTime("41"), now);
        return observed && (covered == Coverage.UNAVAILABLE || timeline.intervals().isEmpty())
                ? Coverage.PARTIAL : covered;
    }

    private Instant migrationTime(String version) {
        return jdbc.query("""
                SELECT installed_on FROM flyway_schema_history WHERE version=? AND success=TRUE
                """, (rs, row) -> rs.getTimestamp(1).toInstant(), version).stream().findFirst().orElse(null);
    }

    private static Coverage coverageSince(CampaignTimeline.Result timeline, Instant availableAt, Instant now) {
        if (timeline.intervals().isEmpty()) return timeline.coverage();
        if (availableAt == null || timeline.intervals().stream().noneMatch(
                interval -> (interval.endAt() == null ? now : interval.endAt()).isAfter(availableAt))) {
            return Coverage.UNAVAILABLE;
        }
        return timeline.coverage() == Coverage.COMPLETE && timeline.intervals().stream().noneMatch(
                interval -> interval.startAt().isBefore(availableAt)) ? Coverage.COMPLETE : Coverage.PARTIAL;
    }

    private Long layoutId(String evidence) {
        if (evidence == null) return null;
        try {
            JsonNode node = json.readTree(evidence);
            // JSON columns in test engines may return a JSON-escaped string.
            if (node.isTextual()) node = json.readTree(node.asText());
            JsonNode id = node.path("selectedLayoutId");
            return id.isIntegralNumber() && id.canConvertToLong() && id.asLong() > 0 ? id.asLong() : null;
        } catch (JsonProcessingException exception) {
            return null;
        }
    }
}
