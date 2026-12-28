package vn.edu.fpt.paspm.recommendation;

import java.math.BigDecimal;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.RoundingMode;
import java.util.*;

/** Presence in immutable historical baskets; quantities and SPMF support are not evidence. */
public final class TransactionEvidence {
    private final int total;private final Map<Integer,BitSet> baskets=new HashMap<>();
    public TransactionEvidence(List<Set<Integer>> transactions) {
        total=transactions==null?0:transactions.size();
        for(int basket=0;basket<total;basket++)for(int product:transactions.get(basket))baskets.computeIfAbsent(product,ignored->new BitSet()).set(basket);
    }
    public int transactionCount(){return total;}
    /** Exact basket counts of one group; every rule and metric starts from these, never from a rounded ratio. */
    public record Counts(int total,int support,Integer anchorSupport,Integer restSupport,int anySupport,PairCounts lowestPair) {
        boolean liftAboveOne(){return anchorSupport!=null&&(long)support*total>(long)anchorSupport*restSupport;}
    }
    /** The two products of a group that are bought together the least, compared with chance. */
    public record PairCounts(int productA,int productB,int together,int supportA,int supportB) {
        boolean liftAboveOne(int total){return (long)together*total>(long)supportA*supportB;}
        private boolean lowerThan(PairCounts other){return (long)together*other.supportA*other.supportB<(long)other.together*supportA*supportB;}
    }
    /** Null when the frozen source has no baskets. */
    public Counts count(List<Integer> productIds,Integer anchorProductId) {
        if(total==0)return null;
        var ids=productIds.stream().distinct().sorted().toList();
        var all=together(ids);var any=new BitSet();ids.forEach(id->any.or(baskets(id)));
        Integer anchor=null,rest=null;
        if(anchorProductId!=null) {
            anchor=baskets(anchorProductId).cardinality();
            rest=together(ids.stream().filter(id->!id.equals(anchorProductId)).toList()).cardinality();
        }
        PairCounts lowest=null;
        for(int i=0;i<ids.size();i++)for(int j=i+1;j<ids.size();j++) {
            var pair=new PairCounts(ids.get(i),ids.get(j),together(List.of(ids.get(i),ids.get(j))).cardinality(),baskets(ids.get(i)).cardinality(),baskets(ids.get(j)).cardinality());
            if(lowest==null||pair.lowerThan(lowest))lowest=pair;
        }
        return new Counts(total,all.cardinality(),anchor,rest,any.cardinality(),lowest);
    }
    public Evidence measure(List<Integer> productIds,Integer anchorProductId) {
        if(total==0)return new Evidence(0,null,null,null,null,"EVIDENCE_UNAVAILABLE");
        var group=new TreeSet<>(productIds);if(anchorProductId!=null)group.add(anchorProductId);
        int support=together(List.copyOf(group)).cardinality();
        Integer anchor=anchorProductId==null?null:baskets(anchorProductId).cardinality();
        return new Evidence(total,support,ratio(support,total),anchor,
            anchor==null||anchor==0?null:ratio(support,anchor),anchor!=null&&anchor==0?"ZERO_ANCHOR_SUPPORT":"AVAILABLE");
    }
    private BitSet baskets(int product){return baskets.getOrDefault(product,new BitSet());}
    private BitSet together(List<Integer> products) {
        var result=new BitSet();if(products.isEmpty())return result;
        result.or(baskets(products.get(0)));products.forEach(product->result.and(baskets(product)));return result;
    }
    private static BigDecimal ratio(int numerator,int denominator){return BigDecimal.valueOf(numerator).divide(BigDecimal.valueOf(denominator),6,RoundingMode.HALF_UP);}
    @Schema(name="RecTransactionEvidence",description="Presence counts from one immutable source dataset; ratios displayed at six decimal places, decisions use exact counts")
    public record Evidence(int totalTransactions,@Schema(types={"integer","null"}) Integer supportCount,
        @Schema(types={"number","null"}) BigDecimal supportRatio,@Schema(types={"integer","null"}) Integer anchorSupportCount,
        @Schema(types={"number","null"}) BigDecimal confidence,
        @Schema(allowableValues={"AVAILABLE","EVIDENCE_UNAVAILABLE","ZERO_ANCHOR_SUPPORT"}) String status) {}
}
