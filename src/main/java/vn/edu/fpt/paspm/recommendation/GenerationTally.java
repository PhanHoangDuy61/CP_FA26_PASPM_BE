package vn.edu.fpt.paspm.recommendation;

import java.util.*;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;
import vn.edu.fpt.paspm.recommendation.RecommendationGenerationRepository.TypeResult;
import vn.edu.fpt.paspm.recommendation.RecommendationSummaryContracts.RecSkipReason;

/** Counts one generation per type: recommendations created or reused, and skipped groups and checks per reason. */
final class GenerationTally {
    private static final class Counts {
        int created,reused,skippedGroups,skippedChecks;
        final Map<String,Set<Long>> groups=new TreeMap<>();final Map<String,Integer> checks=new HashMap<>();
    }
    private final Map<RecType,Counts> byType=new EnumMap<>(RecType.class);
    GenerationTally(Collection<RecType> types){types.forEach(type->byType.put(type,new Counts()));}

    void rules(RecommendationRules.Result result) {
        var used=EnumSet.noneOf(RecType.class);result.candidates().forEach(candidate->used.add(candidate.type()));
        var skipped=EnumSet.noneOf(RecType.class);
        for(var skip:result.skipped()) {
            var counts=byType.get(skip.type());counts.skippedChecks++;skipped.add(skip.type());
            counts.groups.computeIfAbsent(skip.reason(),ignored->new HashSet<>()).add(skip.patternId());
            counts.checks.merge(skip.reason(),1,Integer::sum);
        }
        skipped.removeAll(used);skipped.forEach(type->byType.get(type).skippedGroups++);
    }
    void created(RecType type){byType.get(type).created++;}
    void reused(RecType type){byType.get(type).reused++;}
    boolean createdAny(){return byType.values().stream().anyMatch(counts->counts.created>0);}
    Map<RecType,TypeResult> results() {
        var results=new EnumMap<RecType,TypeResult>(RecType.class);
        byType.forEach((type,counts)->results.put(type,new TypeResult(counts.created,counts.reused,counts.skippedGroups,counts.skippedChecks,
            counts.groups.entrySet().stream().map(e->new RecSkipReason(e.getKey(),e.getValue().size(),counts.checks.get(e.getKey()))).toList())));
        return results;
    }
}
