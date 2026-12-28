package vn.edu.fpt.paspm.recommendation;

import java.math.*;
import java.util.*;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;

/** Items 8-10: metrics and label of one recommendation, from exact counts of its frozen baskets and its frozen weights. RecommendationExplanation words them. */
final class RecommendationAnalysis {
    static final int LABEL_MIN_SUPPORT=2;
    private RecommendationAnalysis() {}

    /** Null when the counts or a weight are missing: the caller then shows "Not available" instead of a guess. */
    static RecAnalysis of(RecType type,List<Integer> productIds,Integer anchor,TransactionEvidence.Counts counts,Map<Integer,BigDecimal> weights,int utilityRank,int runGroups) {
        if(counts==null||!weights.keySet().containsAll(productIds))return null;
        int total=counts.total(),support=counts.support();var pair=counts.lowestPair();
        var priority=productIds.stream().filter(id->weights.get(id).compareTo(BigDecimal.ONE)>0).toList();
        boolean together=support>=LABEL_MIN_SUPPORT&&pair!=null&&pair.liftAboveOne(total);
        var metrics=new RecMetrics(total,support,ratio(support,total),counts.anchorSupport(),counts.restSupport(),counts.anySupport(),
            counts.anchorSupport()==null?null:ratio(support,counts.anchorSupport()),
            counts.anchorSupport()==null?null:lift(support,counts.anchorSupport(),counts.restSupport(),total),ratio(support,counts.anySupport()),
            pair==null?null:new RecPairLift(pair.productA(),pair.productB(),pair.together(),lift(pair.together(),pair.supportA(),pair.supportB(),total)),
            together,!priority.isEmpty(),priority,utilityRank,runGroups);
        var label=together?priority.isEmpty()?RecLabel.BEHAVIOR:RecLabel.HYBRID:priority.isEmpty()?RecLabel.VALUE_ONLY:RecLabel.BUSINESS;
        return new RecAnalysis(label,metrics,List.of(),null,List.of());
    }
    /** The counts the present rules need, read back from stored metrics. */
    static TransactionEvidence.Counts counts(RecMetrics m) {
        return new TransactionEvidence.Counts(m.totalTransactions(),m.supportCount(),m.anchorSupportCount(),m.restSupportCount(),m.anySupportCount(),null);
    }
    private static BigDecimal ratio(int part,int whole){return BigDecimal.valueOf(part).divide(BigDecimal.valueOf(whole),6,RoundingMode.HALF_UP);}
    private static BigDecimal lift(int together,int a,int b,int total) {
        return BigDecimal.valueOf((long)together*total).divide(BigDecimal.valueOf((long)a*b),6,RoundingMode.HALF_UP);
    }
}
