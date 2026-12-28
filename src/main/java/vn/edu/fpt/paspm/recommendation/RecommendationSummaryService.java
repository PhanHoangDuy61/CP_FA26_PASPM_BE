package vn.edu.fpt.paspm.recommendation;

import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import vn.edu.fpt.paspm.catalog.CatalogAccess;
import vn.edu.fpt.paspm.mining.MiningRepository;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.RecType;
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
        var types=new ArrayList<RecTypeSummary>();
        for(var type:RecType.values()) {
            var result=stored.get(type);
            types.add(result==null?new RecTypeSummary(type,null,null,null,null,null):
                new RecTypeSummary(type,result.created(),result.reused(),result.skippedGroups(),result.skippedChecks(),result.reasons()));
        }
        return new RecRunSummary(runId,run.snapshotId(),run.patternCount()==null?0:run.patternCount(),
            state(store,runId,stored.keySet()),last,List.copyOf(types));
    }
    /** RULES_CHANGED: something was generated, but not every generated type with the present policy and rules (item 7). */
    private GenerationState state(int store,long run,Set<RecType> generated) {
        if(generated.isEmpty())return recommendations.anyFromRun(store,run)?GenerationState.RULES_CHANGED:GenerationState.NOT_GENERATED;
        return generations.generatedTypes(store,run,policies.current(store)).containsAll(generated)?GenerationState.UP_TO_DATE:GenerationState.RULES_CHANGED;
    }
}
