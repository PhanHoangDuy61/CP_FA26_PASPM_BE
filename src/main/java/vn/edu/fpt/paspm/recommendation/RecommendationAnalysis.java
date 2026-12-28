package vn.edu.fpt.paspm.recommendation;

import java.math.*;
import java.util.*;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;

/** Items 8-10: metrics, label and plain sentences of one recommendation, from exact counts of its frozen baskets and its frozen weights. */
final class RecommendationAnalysis {
    private static final int LABEL_MIN_SUPPORT=2;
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
        return new RecAnalysis(label,metrics,List.of(purchase(type,productIds.size(),metrics),priority(label,productIds.size(),priority.size())));
    }
    /** The counts the present rules need, read back from stored metrics. */
    static TransactionEvidence.Counts counts(RecMetrics m) {
        return new TransactionEvidence.Counts(m.totalTransactions(),m.supportCount(),m.anchorSupportCount(),m.restSupportCount(),m.anySupportCount(),null);
    }
    private static String purchase(RecType type,int size,RecMetrics m) {
        String baskets="in "+number(m.supportCount())+" of "+number(m.totalTransactions())+" baskets ("+percent(m.supportCount(),m.totalTransactions())+")";
        if(type==RecType.BANNER) {
            String rank="Number "+number(m.utilityRank())+" of "+number(m.runGroupCount())+" mined groups by weighted value; ";
            return rank+(size==1?"one product alone gives no co-purchase evidence.":"its "+size+" products were bought together "+baskets+".");
        }
        if(type==RecType.CROSS_SELL)
            return "Bought together "+baskets+": "+percent(m.supportCount(),m.anchorSupportCount())+" of the "+number(m.anchorSupportCount())
                +" baskets with the main product also held "+(size==2?"the other product, ":"the other products, ")+times(m.lift())+".";
        String lowest=times(m.lowestPairLift().lift());
        return "These "+size+" products were bought together "+baskets+(size==2?", "+lowest:"; the weakest pair was bought together "+lowest)+".";
    }
    private static String priority(RecLabel label,int size,int priority) {
        if(priority>0)return priority+" of "+size+(size==1?" product has":" products has").replace("has",priority==1?"has":"have")+" a priority weight above 1.";
        return "No product has a priority weight above 1"+(label==RecLabel.VALUE_ONLY?": high value only, check carefully.":".");
    }
    private static String times(BigDecimal lift){return lift.setScale(2,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()+" times as often as expected by chance";}
    private static String percent(int part,int whole) {
        var value=BigDecimal.valueOf(part*100L).divide(BigDecimal.valueOf(whole),6,RoundingMode.HALF_UP);
        return value.setScale(value.compareTo(BigDecimal.ONE)<0?2:1,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()+"%";
    }
    private static String number(int value){return String.format(Locale.US,"%,d",value);}
    private static BigDecimal ratio(int part,int whole){return BigDecimal.valueOf(part).divide(BigDecimal.valueOf(whole),6,RoundingMode.HALF_UP);}
    private static BigDecimal lift(int together,int a,int b,int total) {
        return BigDecimal.valueOf((long)together*total).divide(BigDecimal.valueOf((long)a*b),6,RoundingMode.HALF_UP);
    }
}
