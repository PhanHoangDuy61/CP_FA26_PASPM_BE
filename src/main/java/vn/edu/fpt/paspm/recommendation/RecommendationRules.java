package vn.edu.fpt.paspm.recommendation;

import java.math.BigDecimal;
import java.util.*;
import org.springframework.stereotype.Component;
import static vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;

@Component
public class RecommendationRules {
    public record Candidate(RecType type,List<Integer> productIds,Integer anchor,BigDecimal utility,
        TransactionEvidence.Evidence evidence,List<String> explanation) {}
    public record Result(List<Candidate> candidates,List<RecSkipped> skipped) {}
    public Result apply(FrozenEvidenceReader.Source source,FrozenEvidenceReader.SourcePattern pattern,List<RecType> types,RecPolicy policy) {
        var candidates=new ArrayList<Candidate>();var skipped=new ArrayList<RecSkipped>();
        for(var type:types.stream().sorted().toList()) {
            var ids=pattern.productIds();
            // A group that cannot qualify whatever the main product is counts as one check.
            String group=groupRejection(type,ids.size(),policy);
            if(group!=null){skipped.add(new RecSkipped(pattern.patternId(),type,null,group));continue;}
            List<Integer> anchors=type==RecType.CROSS_SELL?ids:Collections.singletonList(null);
            for(Integer anchor:anchors) {
                String rejected=rejection(type,ids.size(),source.evidence().count(ids,anchor),type==RecType.BANNER?source.utilityRank(pattern):0,policy);
                if(rejected!=null){skipped.add(new RecSkipped(pattern.patternId(),type,anchor,rejected));continue;}
                var evidence=source.evidence().measure(ids,anchor);
                var explanation=List.of("Rule "+policy.ruleVersion()+" / policy "+policy.version()+": "+type,
                    "Completed mining run "+source.run().runId()+", pattern "+pattern.patternId()+", immutable snapshot "+source.snapshot().snapshotId(),
                    "Utility "+pattern.utility().toPlainString()+" uses frozen weighted utility units; it is not purchase probability",
                    "Historical support="+evidence.supportCount()+"/"+evidence.totalTransactions()+"; confidence="+evidence.confidence()+"; anchor="+anchor,
                    "Live eligibility is checked separately; expiry priority is shown per Product and does not alter ranking utility",
                    "Rank policy: eligibility, frozen utility descending within source run, support descending, canonical Product key, type and anchor",
                    "Historical co-occurrence does not establish causality");
                candidates.add(new Candidate(type,ids,anchor,pattern.utility(),evidence,explanation));
            }
        }
        return new Result(List.copyOf(candidates),List.copyOf(skipped));
    }
    /** The first rule of {@code F06_RULES_V2} the group does not meet, or null. Counts are exact; {@code counts} is null without transaction evidence. */
    static String rejection(RecType type,int size,TransactionEvidence.Counts counts,int utilityRank,RecPolicy policy) {
        String group=groupRejection(type,size,policy);if(group!=null)return group;
        if(type==RecType.BANNER)return utilityRank>policy.bannerTopN()?"BANNER_BELOW_TOP_N":null;
        if(counts==null)return "TRANSACTION_EVIDENCE_UNAVAILABLE";
        if(counts.support()<policy.minSupportCount())return "SUPPORT_POLICY_NOT_MET";
        if(type==RecType.FBT&&below(counts.support(),policy.minSupportRatio(),counts.total()))return "SUPPORT_POLICY_NOT_MET";
        if(type==RecType.CROSS_SELL) {
            if(below(counts.support(),policy.minConfidence(),counts.anchorSupport()))return "CONFIDENCE_POLICY_NOT_MET";
            if(!counts.liftAboveOne())return "LIFT_NOT_ABOVE_ONE";
        }
        return null;
    }
    private static String groupRejection(RecType type,int size,RecPolicy policy) {
        if(type!=RecType.BANNER&&size<2)return "PATTERN_REQUIRES_AT_LEAST_TWO_PRODUCTS";
        return type==RecType.BUNDLE&&size>policy.maxBundleSize()?"BUNDLE_EXCEEDS_MAX_SIZE":null;
    }
    private static boolean below(int count,java.math.BigDecimal ratio,int of) {
        return BigDecimal.valueOf(count).compareTo(ratio.multiply(BigDecimal.valueOf(of)))<0;
    }
}
