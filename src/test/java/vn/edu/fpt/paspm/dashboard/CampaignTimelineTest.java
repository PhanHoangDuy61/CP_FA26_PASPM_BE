package vn.edu.fpt.paspm.dashboard;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class CampaignTimelineTest {
    private static final Instant FIRST = Instant.parse("2026-12-04T15:00:00Z");
    private static final Instant END = FIRST.plusSeconds(100);
    private static final Instant RESTORE = END.plusSeconds(100);
    private static final Instant NOW = RESTORE.plusSeconds(100);

    @Test
    void reconstructsHalfOpenIntervalsWithRollbackAndPreservesTheGap() {
        var result = CampaignTimeline.reconstruct("ACTIVE", List.of(
                new CampaignTimeline.Transition("PUBLISHED", "ACTIVE", FIRST, 15L),
                new CampaignTimeline.Transition("ACTIVE", "ENDED", END, null),
                new CampaignTimeline.Transition("ENDED", "ACTIVE", RESTORE, null)), NOW);
        assertEquals(CampaignAnalyticsContracts.Coverage.COMPLETE, result.coverage());
        assertEquals(List.of(new CampaignAnalyticsContracts.ActivationInterval(FIRST, END, 15L),
                new CampaignAnalyticsContracts.ActivationInterval(RESTORE, null, null)), result.intervals());
    }

    @Test
    void missingTransitionEvidenceDoesNotProduceAnInventedInterval() {
        var result = CampaignTimeline.reconstruct("ENDED", List.of(
                new CampaignTimeline.Transition("ACTIVE", "ENDED", END, null)), NOW);
        assertEquals(CampaignAnalyticsContracts.Coverage.UNAVAILABLE, result.coverage());
        assertTrue(result.intervals().isEmpty());
        assertEquals(CampaignAnalyticsContracts.Coverage.COMPLETE,
                CampaignTimeline.reconstruct("DRAFT", List.of(), NOW).coverage());
    }

    @Test
    void incompleteTailPreservesVerifiedIntervalsWithoutClaimingCompleteCoverage() {
        var result = CampaignTimeline.reconstruct("ACTIVE", List.of(
                new CampaignTimeline.Transition("PUBLISHED", "ACTIVE", FIRST, 15L),
                new CampaignTimeline.Transition("ACTIVE", "ENDED", END, null)), NOW);
        assertEquals(CampaignAnalyticsContracts.Coverage.PARTIAL, result.coverage());
        assertEquals(List.of(new CampaignAnalyticsContracts.ActivationInterval(FIRST, END, 15L)), result.intervals());
    }

    @Test
    void missingInactiveBoundaryCannotBridgeAcrossConsecutiveStarts() {
        var result = CampaignTimeline.reconstruct("ACTIVE", List.of(
                new CampaignTimeline.Transition("PUBLISHED", "ACTIVE", FIRST, 15L),
                new CampaignTimeline.Transition("ENDED", "ACTIVE", RESTORE, 20L)), NOW);
        assertEquals(CampaignAnalyticsContracts.Coverage.PARTIAL, result.coverage());
        assertEquals(List.of(new CampaignAnalyticsContracts.ActivationInterval(RESTORE, null, 20L)), result.intervals());
    }
}
