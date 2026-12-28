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
    public RecommendationSummaryService(RecommendationGenerationRepository generations,MiningRepository mining,CatalogAccess access) {
        this.generations=generations;this.mining=mining;this.access=access;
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
            last==null?GenerationState.NOT_GENERATED:GenerationState.UP_TO_DATE,last,List.copyOf(types));
    }
}
