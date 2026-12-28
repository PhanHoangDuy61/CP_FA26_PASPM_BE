package vn.edu.fpt.paspm.recommendation;

import java.math.*;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import vn.edu.fpt.paspm.catalog.CatalogAccess;
import vn.edu.fpt.paspm.mining.MiningRepository;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;
import vn.edu.fpt.paspm.recommendation.RecommendationSummaryContracts.*;

@Service
@PreAuthorize("hasAnyRole('STORE_ADMIN','MERCHANDISER')")
public class RecommendationSummaryService {
    private final RecommendationGenerationRepository generations;private final MiningRepository mining;private final CatalogAccess access;
    private final RecommendationRepository recommendations;private final RecommendationPolicyService policies;
    public RecommendationSummaryService(RecommendationGenerationRepository generations,MiningRepository mining,CatalogAccess access,RecommendationRepository recommendations,RecommendationPolicyService policies) {
        this.generations=generations;this.mining=mining;this.access=access;this.recommendations=recommendations;this.policies=policies;
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public RecRunSummary summary(Jwt jwt,long runId) {
        int store=access.currentStoreId(jwt);var run=mining.run(store,runId);
        var last=generations.latest(store,runId);var stored=generations.latestByType(store,runId);
        var items=recommendations.runItems(store,runId);
        var rules=new RuleView(policies.current(store),recommendations.analyses(store,items.stream().map(RecommendationRepository.RunItem::id).toList()));
        var used=new HashSet<String>();var reviews=new EnumMap<RecType,Reviews>(RecType.class);
        for(var type:RecType.values())reviews.put(type,new Reviews());
        for(var item:items) {
            if(item.type()!=RecType.BANNER)used.add(item.key());
            reviews.get(item.type()).add(item,rules);
        }
        var types=new ArrayList<RecTypeSummary>();
        for(var type:RecType.values()) {
            var result=stored.get(type);
            var counts=reviews.get(type);int approved=counts.count(ReviewStatus.APPROVED),rejected=counts.count(ReviewStatus.REJECTED);
            var rate=approved+rejected==0?null:BigDecimal.valueOf(approved).divide(BigDecimal.valueOf(approved+rejected),4,RoundingMode.HALF_UP);
            types.add(result==null?new RecTypeSummary(type,null,null,null,null,null,approved,rejected,counts.count(ReviewStatus.PENDING_REVIEW),counts.hidden.size(),rate):
                new RecTypeSummary(type,result.created(),result.reused(),result.skippedGroups(),result.skippedChecks(),result.reasons(),approved,rejected,counts.count(ReviewStatus.PENDING_REVIEW),counts.hidden.size(),rate));
        }
        return new RecRunSummary(runId,run.snapshotId(),run.patternCount()==null?0:run.patternCount(),used.size(),
            state(store,runId,stored.keySet()),last,List.copyOf(types));
    }
    /** One entry per group: copies of a group share the status of the latest review. */
    private static final class Reviews {
        final Map<String,ReviewStatus> groups=new HashMap<>();final Set<String> hidden=new HashSet<>();
        void add(RecommendationRepository.RunItem item,RuleView rules) {
            String group=rules.group(item.id());var decision=rules.decision(item.id());
            var status=decision==null?item.status():decision.reviewStatus();groups.put(group,status);
            if(status==ReviewStatus.PENDING_REVIEW&&rules.check(item.id(),item.type(),item.key().split(",").length,item.status(),item.ruleVersion(),item.policyVersion()).hiddenByDefault())hidden.add(group);
        }
        int count(ReviewStatus status){return (int)groups.values().stream().filter(status::equals).count();}
    }
    /** RULES_CHANGED: something was generated, but not every generated type with the present policy and rules (item 7). */
    private GenerationState state(int store,long run,Set<RecType> generated) {
        if(generated.isEmpty())return recommendations.anyFromRun(store,run)?GenerationState.RULES_CHANGED:GenerationState.NOT_GENERATED;
        return generations.generatedTypes(store,run,policies.current(store)).containsAll(generated)?GenerationState.UP_TO_DATE:GenerationState.RULES_CHANGED;
    }
}
