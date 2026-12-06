package vn.edu.fpt.paspm.dashboard;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static vn.edu.fpt.paspm.dashboard.CampaignAnalyticsContracts.ActivationInterval;
import static vn.edu.fpt.paspm.dashboard.CampaignAnalyticsContracts.Coverage;

final class CampaignTimeline {
    private CampaignTimeline() {}

    record Transition(String oldStatus, String newStatus, Instant occurredAt, Long layoutId) {}
    record Result(List<ActivationInterval> intervals, Coverage coverage) {}

    static Result reconstruct(String status, List<Transition> transitions, Instant now) {
        var intervals = new ArrayList<ActivationInterval>();
        Transition started = null;
        Instant previous = null;
        boolean incomplete = false;
        boolean everActive = false;
        for (Transition transition : transitions) {
            Instant at = transition.occurredAt();
            if (at.isAfter(now) || (previous != null && at.isBefore(previous))) {
                incomplete = true;
                started = null;
                continue;
            }
            previous = at;
            if ("ACTIVE".equals(transition.newStatus())) {
                boolean restored = "ENDED".equals(transition.oldStatus());
                if (!restored && !"PUBLISHED".equals(transition.oldStatus())) {
                    incomplete = true;
                    started = null;
                    continue;
                }
                if (started != null || (restored && !everActive) || (!restored && everActive)) incomplete = true;
                started = transition;
                everActive = true;
            } else if ("ACTIVE".equals(transition.oldStatus())) {
                if (started == null || !"ENDED".equals(transition.newStatus())) {
                    incomplete = true;
                } else {
                    intervals.add(new ActivationInterval(started.occurredAt(), at, started.layoutId()));
                }
                started = null;
            }
        }
        if ("ACTIVE".equals(status) && started != null) {
            intervals.add(new ActivationInterval(started.occurredAt(), null, started.layoutId()));
        } else if (started != null || "ACTIVE".equals(status) || ("ENDED".equals(status) && !everActive)
                || (everActive && !List.of("ACTIVE", "ENDED").contains(status))) {
            incomplete = true;
        }
        Coverage coverage = incomplete ? (intervals.isEmpty() ? Coverage.UNAVAILABLE : Coverage.PARTIAL) : Coverage.COMPLETE;
        return new Result(List.copyOf(intervals), coverage);
    }
}
