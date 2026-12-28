package vn.edu.fpt.paspm.recommendation;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import vn.edu.fpt.paspm.catalog.CatalogAccess;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;

/** Runs before a read, in its own transaction, so older recommendations get their analysis the first time they are shown. */
@Component
@PreAuthorize("hasAnyRole('STORE_ADMIN','MERCHANDISER')")
public class RecommendationAnalysisAccess {
    private final RecommendationAnalysisService analyses;private final RecommendationRepository repository;private final CatalogAccess access;
    public RecommendationAnalysisAccess(RecommendationAnalysisService analyses,RecommendationRepository repository,CatalogAccess access) {
        this.analyses=analyses;this.repository=repository;this.access=access;
    }
    public void prepare(Jwt jwt,long id){analyses.complete(access.currentStoreId(jwt),java.util.List.of(id));}
    public void prepareRun(Jwt jwt,long run){analyses.completeRun(access.currentStoreId(jwt),run);}
    public void prepareList(Jwt jwt,Long run,Integer snapshot,RecType type,ReviewStatus status,int page,int size) {
        int store=access.currentStoreId(jwt);
        if(run!=null){analyses.completeRun(store,run);return;}
        // The read itself reports an invalid page.
        if(page>=0&&size>=1&&size<=100)analyses.complete(store,repository.ids(store,snapshot,type,status,size,(long)page*size));
    }
}
