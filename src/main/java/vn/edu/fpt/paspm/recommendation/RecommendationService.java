package vn.edu.fpt.paspm.recommendation;

import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import vn.edu.fpt.paspm.auth.AuthService;
import vn.edu.fpt.paspm.catalog.CatalogAccess;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.mining.*;
import static vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;

@Service
@PreAuthorize("hasAnyRole('STORE_ADMIN','MERCHANDISER')")
public class RecommendationService {
    private static final int MAX_GENERATED_CANDIDATES=10000;
    private final FrozenEvidenceReader source;private final RecommendationRules rules;private final RecommendationRepository repository;
    private final RecommendationPolicyService policies;private final ProductEligibilityService eligibility;
    private final CatalogAccess access;private final AuthService auth;private final MiningRepository mining;
    private final RecommendationGenerationRepository generations;private final RecommendationAnalysisService analyses;
    public RecommendationService(FrozenEvidenceReader source,RecommendationRules rules,RecommendationRepository repository,
        RecommendationPolicyService policies,ProductEligibilityService eligibility,CatalogAccess access,AuthService auth,MiningRepository mining,RecommendationGenerationRepository generations,RecommendationAnalysisService analyses) {
        this.source=source;this.rules=rules;this.repository=repository;this.policies=policies;this.eligibility=eligibility;this.access=access;this.auth=auth;this.mining=mining;this.generations=generations;this.analyses=analyses;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) @PreAuthorize("hasRole('MERCHANDISER')")
    public RecGenerationResult generate(Jwt jwt,RecGenerateRequest request) {
        int store=access.currentStoreId(jwt);
        if(new HashSet<>(request.types()).size()!=request.types().size())throw new ApiException(400,"Recommendation types must be unique");
        policies.lock(store);var policy=policies.current(store);var input=source.read(store,request.miningRunId());
        int created=0,reused=0;var ids=new LinkedHashSet<Long>();var skipped=new ArrayList<RecSkipped>();
        var current=new HashMap<String,RecommendationVersionedContracts.EligibilityV2>();Integer actor=null;
        var tally=new GenerationTally(request.types());
        var groups=new RecommendationGroups(input,repository.copies(store,input.snapshot().snapshotId()));
        for(var pattern:input.patterns()) {
            var result=rules.apply(input,pattern,request.types(),policy);skipped.addAll(result.skipped());tally.rules(result);
            for(var candidate:result.candidates()) {
                if(ids.size()>=MAX_GENERATED_CANDIDATES)throw new ApiException(409,"Generation exceeds the 10000 candidate safety limit; request fewer types");
                String key=canonical(candidate.productIds());
                String identity=groups.identity(candidate.type(),key,candidate.anchor(),candidate.utility());
                var existing=groups.deciding(identity);Long id=existing==null?null:existing.id();
                if(id==null) {
                    var check=current.computeIfAbsent(key,k->eligibility.check(store,candidate.productIds(),policy));
                    if(actor==null)actor=auth.current(jwt).id();
                    id=repository.create(store,actor,input.snapshot().snapshotId(),identity,key,candidate,policy,check);created++;tally.created(candidate.type());
                } else {reused++;tally.reused(candidate.type());}
                repository.source(store,id,new RecSource(input.run().runId(),pattern.patternId(),input.run().requestId(),input.snapshot().snapshotId(),input.run().algorithm().name(),input.run().libraryVersion(),input.run().conversionVersion(),input.inputHash(),input.snapshot().sourceHash(),input.snapshot().matrixHash(),input.minUtilMode(),input.minUtilValue(),input.run().minUtilSpmf(),input.effectiveMinUtility(),pattern.utility(),input.snapshot().asOfDate()));
                ids.add(id);
            }
        }
        if(tally.createdAny()||!generations.generatedTypes(store,input.run().runId(),policy).containsAll(request.types())) {
            if(actor==null)actor=auth.current(jwt).id();
            generations.save(store,input.run().runId(),actor,policy,input.patterns().size(),tally.results());
        }
        analyses.complete(store,input);
        return new RecGenerationResult(input.run().runId(),input.snapshot().snapshotId(),policy.version(),policy.ruleVersion(),created,reused,List.copyOf(ids),List.copyOf(skipped));
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public RecView get(Jwt jwt,long id){int store=access.currentStoreId(jwt);return view(repository.find(store,id,false),null,null);}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public RecPage list(Jwt jwt,Long run,Integer snapshot,RecType type,ReviewStatus status,RecVisibility visibility,int page,int size) {
        if(page<0||size<1||size>100)throw new ApiException(400,"page must be >=0 and pageSize in 1..100");
        if(run==null&&visibility!=RecVisibility.ALL)throw new ApiException(400,"visibility needs miningRunId");
        int store=access.currentStoreId(jwt);if(run!=null)mining.run(store,run);
        long total=repository.count(store,run,snapshot,type,status);
        if(run!=null&&total>MAX_GENERATED_CANDIDATES)throw new ApiException(409,"Rank scope exceeds 10000 candidates; narrow type or reviewStatus filters");
        var stored=repository.list(store,run,snapshot,type,status,run==null?size:MAX_GENERATED_CANDIDATES,run==null?(long)page*size:0);var cache=new HashMap<String,RecommendationVersionedContracts.EligibilityV2>();
        var views=new ArrayList<RecView>();
        var relations=repository.relations(store,ids(stored));var rules=new RuleView(policies.current(store),repository.analyses(store,ids(stored)));
        var seasons=new HashMap<Integer,List<EndedSeason>>();
        for(var record:stored)views.add(view(record,null,cache,relations,seasons,rules));
        Integer hidden=run==null?null:(int)views.stream().filter(v->v.ruleCheck().hiddenByDefault()).count();
        if(visibility!=RecVisibility.ALL){views.removeIf(v->v.ruleCheck().hiddenByDefault()!=(visibility==RecVisibility.HIDDEN));total=views.size();}
        if(run!=null)views.sort(Comparator.comparingInt((RecView v)->v.currentEligibility().status().ordinal())
            .thenComparing(RecView::utility,Comparator.reverseOrder())
            .thenComparing(v->v.evidence().supportCount(),Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(v->canonical(v.productIds())).thenComparing(v->v.type().name())
            .thenComparing(RecView::anchorProductId,Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(RecView::recommendationId));
        int start=run==null?0:(int)Math.min((long)page*size,views.size()),end=Math.min(start+size,views.size());var items=new ArrayList<RecView>();
        for(int i=start;i<end;i++)items.add(withRank(views.get(i),run==null?null:i+1));
        return new RecPage(List.copyOf(items),page,size,total,run==null?"CREATED_DESC":"RANKED_WITHIN_SOURCE_RUN",hidden);
    }
    RecView view(RecommendationRepository.Stored record,Integer rank,Map<String,RecommendationVersionedContracts.EligibilityV2> cache) {
        return view(record,rank,cache,null,new HashMap<>(),new RuleView(policies.current(record.store()),repository.analyses(record.store(),List.of(record.id()))));
    }
    private static List<Long> ids(List<RecommendationRepository.Stored> records){return records.stream().map(RecommendationRepository.Stored::id).toList();}
    /** The present policy and the stored analyses, read once per request. */
    private record RuleView(RecPolicy policy,RecommendationRepository.Analyses stored) {
        RecAnalysis analysis(long id){var row=stored.rows().get(id);return row==null?null:row.analysis();}
        RecRuleCheck check(RecommendationRepository.Stored record) {
            boolean older=!policy.ruleVersion().equals(record.policy().ruleVersion())||policy.version()!=record.policy().version();
            var row=stored.rows().get(record.id());
            if(row==null)return new RecRuleCheck(older,null,null,false);
            var metrics=row.analysis().metrics();
            String unmet=RecommendationRules.rejection(record.type(),record.products().size(),RecommendationAnalysis.counts(metrics),metrics.utilityRank(),policy);
            var decision=stored.decisions().get(row.group());if(decision!=null&&decision.recommendationId()==record.id())decision=null;
            return new RecRuleCheck(older,unmet,decision,record.status()==ReviewStatus.PENDING_REVIEW&&(unmet!=null||decision!=null));
        }
    }
    private RecView view(RecommendationRepository.Stored record,Integer rank,Map<String,RecommendationVersionedContracts.EligibilityV2> cache,RecommendationRepository.Relations relations,Map<Integer,List<EndedSeason>> seasons,RuleView rules) {
        String key=record.policy().minimumSellableQuantity()+"|"+record.key();
        var current=cache==null?eligibility.check(record.store(),record.products(),record.policy()):cache.computeIfAbsent(key,k->eligibility.check(record.store(),record.products(),record.policy()));
        var explanations=new ArrayList<>(record.explanation());explanations.addAll(record.eligibility().warnings());explanations.addAll(current.warnings());
        var ended=seasons.computeIfAbsent(record.snapshot(),id->repository.endedSeasons(record.store(),id,current.asOfDate()));
        for(var season:ended)explanations.add("Season "+season.seasonId()+" ("+season.name()+") used by snapshot "+record.snapshot()+" ended on "+season.endDate()+"; regenerate recommendations from a new snapshot if needed (no automatic re-run)");
        return new RecView(record.id(),record.store(),record.snapshot(),record.type(),record.products(),record.anchor(),record.utility(),record.status(),record.version(),record.policy().ruleVersion(),record.policy(),record.evidence(),record.eligibility(),current,!record.eligibility().fingerprint().equals(current.fingerprint()),record.status()==ReviewStatus.APPROVED&&current.status()==EligibilityStatus.ELIGIBLE,relations==null?repository.sources(record.store(),record.id()):relations.sources().getOrDefault(record.id(),List.of()),List.copyOf(explanations),relations==null?repository.history(record.store(),record.id()):relations.history().getOrDefault(record.id(),List.of()),record.reviewer(),record.reviewedAt(),record.reason(),record.createdAt(),rank,!ended.isEmpty(),ended,rules.analysis(record.id()),rules.check(record));
    }
    private static RecView withRank(RecView v,Integer rank){return new RecView(v.recommendationId(),v.storeId(),v.snapshotId(),v.type(),v.productIds(),v.anchorProductId(),v.utility(),v.reviewStatus(),v.version(),v.ruleVersion(),v.policy(),v.evidence(),v.generationEligibility(),v.currentEligibility(),v.inventoryChanged(),v.readyForConsumption(),v.sources(),v.explanation(),v.reviewHistory(),v.reviewedBy(),v.reviewedAt(),v.reviewReason(),v.createdAt(),rank,v.seasonEnded(),v.endedSeasons(),v.analysis(),v.ruleCheck());}
    static String canonical(List<Integer> ids){return ids.stream().map(Object::toString).collect(java.util.stream.Collectors.joining(","));}
}
