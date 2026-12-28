package vn.edu.fpt.paspm.recommendation;

import java.util.*;
import org.slf4j.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;

/**
 * Fills the separate analysis table for recommendations that have none yet: new, reused and older ones. The recommendation itself is
 * never changed. When the frozen source is missing or fails its check nothing is stored, and the reader shows "Not available".
 */
@Service
public class RecommendationAnalysisService {
    private static final Logger LOG=LoggerFactory.getLogger(RecommendationAnalysisService.class);
    private final RecommendationRepository repository;private final FrozenEvidenceReader source;
    public RecommendationAnalysisService(RecommendationRepository repository,FrozenEvidenceReader source){this.repository=repository;this.source=source;}

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public void completeRun(int store,long run) {
        if(repository.runNeedsAnalysis(store,run))fromRun(store,run);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public void complete(int store,List<Long> recommendations) {
        for(long run:repository.runsNeedingAnalysis(store,recommendations))fromRun(store,run);
    }
    private void fromRun(int store,long run) {
        FrozenEvidenceReader.Source frozen;
        try {frozen=source.read(store,run);}
        catch(RuntimeException ex){LOG.warn("Recommendation analysis is not available for mining run {}: {}",run,ex.getMessage());return;}
        complete(store,frozen);
    }
    /** Every recommendation of this snapshot that belongs to the frozen source and has no analysis yet. */
    void complete(int store,FrozenEvidenceReader.Source frozen) {
        var stored=repository.copies(store,frozen.snapshot().snapshotId());
        if(stored.stream().allMatch(RecommendationGroups.Copy::analysed))return;
        var groups=new RecommendationGroups(frozen,stored);var fromRun=repository.fromRun(store,frozen.run().runId());
        var ranks=new HashMap<String,Integer>();
        for(var pattern:frozen.patternsByUtility())ranks.putIfAbsent(RecommendationService.canonical(pattern.productIds()),ranks.size()+1);
        var results=new HashMap<String,RecAnalysis>();var rows=new ArrayList<RecommendationRepository.AnalysisRow>();
        for(var copy:stored) {
            var rank=ranks.get(copy.key());
            if(copy.analysed()||rank==null||!(fromRun.contains(copy.id())||groups.recognises(copy.id())))continue;
            var ids=Arrays.stream(copy.key().split(",")).map(Integer::valueOf).toList();
            var analysis=results.computeIfAbsent(copy.type()+"|"+copy.key()+"|"+copy.anchor(),ignored->
                RecommendationAnalysis.of(copy.type(),ids,copy.anchor(),frozen.evidence().count(ids,copy.anchor()),frozen.weights(),rank,frozen.patterns().size()));
            if(analysis!=null)rows.add(new RecommendationRepository.AnalysisRow(copy.id(),groups.identity(copy.type(),copy.key(),copy.anchor(),copy.utility()),analysis));
        }
        repository.saveAnalyses(store,rows);
    }
}
