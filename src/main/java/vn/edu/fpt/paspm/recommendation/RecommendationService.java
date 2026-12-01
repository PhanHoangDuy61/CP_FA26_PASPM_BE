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
import vn.edu.fpt.paspm.recommendation.RecommendationVersionedContracts.EligibilityV2;

@Service
@PreAuthorize("hasAnyRole('STORE_ADMIN','MERCHANDISER')")
public class RecommendationService {
    private static final int MAX_GENERATED_CANDIDATES=10000;
    private final FrozenEvidenceReader source;private final RecommendationRules rules;private final RecommendationRepository repository;
    private final RecommendationPolicyService policies;private final ProductEligibilityService eligibility;
    private final CatalogAccess access;private final AuthService auth;private final MiningRepository mining;
    public RecommendationService(FrozenEvidenceReader source,RecommendationRules rules,RecommendationRepository repository,
        RecommendationPolicyService policies,ProductEligibilityService eligibility,CatalogAccess access,AuthService auth,MiningRepository mining) {
        this.source=source;this.rules=rules;this.repository=repository;this.policies=policies;this.eligibility=eligibility;this.access=access;this.auth=auth;this.mining=mining;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) @PreAuthorize("hasRole('MERCHANDISER')")
    public RecGenerationResult generate(Jwt jwt,RecGenerateRequest request) {
        int store=access.currentStoreId(jwt);
        if(new HashSet<>(request.types()).size()!=request.types().size())throw new ApiException(400,"Recommendation types must be unique");
        policies.lock(store);var policy=policies.current(store);var input=source.read(store,request.miningRunId());
        int created=0,reused=0;var ids=new LinkedHashSet<Long>();var skipped=new ArrayList<RecSkipped>();
        var current=new HashMap<String,RecommendationVersionedContracts.EligibilityV2>();Integer actor=null;
        for(var pattern:input.patterns()) {
            var result=rules.apply(input,pattern,request.types(),policy);skipped.addAll(result.skipped());
            for(var candidate:result.candidates()) {
                if(ids.size()>=MAX_GENERATED_CANDIDATES)throw new ApiException(409,"Generation exceeds the 10000 candidate safety limit; request fewer types");
                String key=canonical(candidate.productIds());
                String identity=MiningInputBuilder.sha(input.snapshot().snapshotId()+"|"+input.inputHash()+"|"+input.run().minUtilSpmf()+"|"+candidate.utility().stripTrailingZeros().toPlainString()+"|"+policy.ruleVersion()+"|"+policy.version()+"|"+key+"|"+candidate.type()+"|"+candidate.anchor());
                Long id=repository.byIdentity(store,identity);
                if(id==null) {
                    var check=current.computeIfAbsent(key,k->eligibility.check(store,candidate.productIds(),policy));
                    if(actor==null)actor=auth.current(jwt).id();
                    id=repository.create(store,actor,input.snapshot().snapshotId(),identity,key,candidate,policy,check);created++;
                } else reused++;
                repository.source(store,id,new RecSource(input.run().runId(),pattern.patternId(),input.run().requestId(),input.snapshot().snapshotId(),input.run().algorithm().name(),input.run().libraryVersion(),input.run().conversionVersion(),input.inputHash(),input.snapshot().sourceHash(),input.snapshot().matrixHash(),input.minUtilMode(),input.minUtilValue(),input.run().minUtilSpmf(),input.effectiveMinUtility(),pattern.utility(),input.snapshot().asOfDate()));
                ids.add(id);
            }
        }
        return new RecGenerationResult(input.run().runId(),input.snapshot().snapshotId(),policy.version(),policy.ruleVersion(),created,reused,List.copyOf(ids),List.copyOf(skipped));
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public RecView get(Jwt jwt,long id){int store=access.currentStoreId(jwt);return view(repository.find(store,id,false));}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public RecPage list(Jwt jwt,Long run,Integer snapshot,RecType type,ReviewStatus status,int page,int size) {
        if(page<0||size<1||size>100)throw new ApiException(400,"page must be >=0 and pageSize in 1..100");
        int store=access.currentStoreId(jwt);if(run!=null)mining.run(store,run);
        long total=repository.count(store,run,snapshot,type,status);
        if(run!=null&&total>MAX_GENERATED_CANDIDATES)throw new ApiException(409,"Rank scope exceeds 10000 candidates; narrow type or reviewStatus filters");
        var stored=repository.list(store,run,snapshot,type,status,run==null?size:MAX_GENERATED_CANDIDATES,run==null?(long)page*size:0);
        if(stored.isEmpty()||(run!=null&&(long)page*size>=stored.size()))
            return new RecPage(List.of(),page,size,total,run==null?"CREATED_DESC":"RANKED_WITHIN_SOURCE_RUN");

        var productIds=new LinkedHashSet<Integer>();
        for(var record:stored)productIds.addAll(record.products());
        var check=eligibility.forList(store,productIds);
        var cache=new HashMap<String,EligibilityV2>();
        var candidates=new ArrayList<Ranked>(stored.size());
        for(var record:stored) {
            var current=cache.computeIfAbsent(record.policy().minimumSellableQuantity()+"|"+record.key(),
                key->check.apply(record.products(),record.policy()));
            candidates.add(new Ranked(record,current,run==null?null:canonical(record.products())));
        }
        if(run!=null)candidates.sort(Comparator.comparingInt((Ranked v)->v.eligibility().status().ordinal())
            .thenComparing(v->v.record().utility(),Comparator.reverseOrder())
            .thenComparing(v->v.record().evidence().supportCount(),Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(Ranked::canonical).thenComparing(v->v.record().type().name())
            .thenComparing(v->v.record().anchor(),Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparingLong(v->v.record().id()));
        int start=run==null?0:(int)((long)page*size);
        var pageCandidates=candidates.subList(start,Math.min(start+size,candidates.size()));
        var relations=repository.relations(store,pageCandidates.stream().map(v->v.record().id()).toList());
        var seasons=new HashMap<Integer,List<EndedSeason>>();
        var items=new ArrayList<RecView>(pageCandidates.size());
        for(int i=0;i<pageCandidates.size();i++) {
            var candidate=pageCandidates.get(i);
            items.add(view(candidate.record(),run==null?null:start+i+1,candidate.eligibility(),relations,seasons));
        }
        return new RecPage(List.copyOf(items),page,size,total,run==null?"CREATED_DESC":"RANKED_WITHIN_SOURCE_RUN");
    }

    private record Ranked(RecommendationRepository.Stored record,EligibilityV2 eligibility,String canonical) {}

    RecView view(RecommendationRepository.Stored record) {
        var current=eligibility.check(record.store(),record.products(),record.policy());
        return view(record,null,current,null,new HashMap<>());
    }

    private RecView view(RecommendationRepository.Stored record,Integer rank,EligibilityV2 current,RecommendationRepository.Relations relations,Map<Integer,List<EndedSeason>> seasons) {
        var explanations=new ArrayList<>(record.explanation());explanations.addAll(record.eligibility().warnings());explanations.addAll(current.warnings());
        var ended=seasons.computeIfAbsent(record.snapshot(),id->repository.endedSeasons(record.store(),id,current.asOfDate()));
        for(var season:ended)explanations.add("Season "+season.seasonId()+" ("+season.name()+") used by snapshot "+record.snapshot()+" ended on "+season.endDate()+"; regenerate recommendations from a new snapshot if needed (no automatic re-run)");
        return new RecView(record.id(),record.store(),record.snapshot(),record.type(),record.products(),record.anchor(),record.utility(),record.status(),record.version(),record.policy().ruleVersion(),record.policy(),record.evidence(),record.eligibility(),current,!record.eligibility().fingerprint().equals(current.fingerprint()),record.status()==ReviewStatus.APPROVED&&current.status()==EligibilityStatus.ELIGIBLE,relations==null?repository.sources(record.store(),record.id()):relations.sources().getOrDefault(record.id(),List.of()),List.copyOf(explanations),relations==null?repository.history(record.store(),record.id()):relations.history().getOrDefault(record.id(),List.of()),record.reviewer(),record.reviewedAt(),record.reason(),record.createdAt(),rank,!ended.isEmpty(),ended);
    }
    private static String canonical(List<Integer> ids){return ids.stream().map(Object::toString).collect(java.util.stream.Collectors.joining(","));}
}
