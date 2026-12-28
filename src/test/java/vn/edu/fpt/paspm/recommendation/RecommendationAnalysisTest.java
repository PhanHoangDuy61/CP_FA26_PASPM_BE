package vn.edu.fpt.paspm.recommendation;

import static org.junit.jupiter.api.Assertions.*;
import static vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;

import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Items 8-10: metrics, label and sentences from exact basket counts. */
class RecommendationAnalysisTest {
    // N=10: {1,2,3}x2 {1,2} {1} {2,3} {4}x4 -> sup1=4 sup2=4 sup3=3, 12=3 13=2 23=3, 123=2, any=5... plus {1}
    static final TransactionEvidence BASKETS=new TransactionEvidence(List.of(Set.of(1,2,3),Set.of(1,2,3),Set.of(1,2),Set.of(1),Set.of(2,3),Set.of(4),Set.of(4),Set.of(4),Set.of(4),Set.of(5)));
    static Map<Integer,BigDecimal> weights(String... values){var map=new HashMap<Integer,BigDecimal>();for(int i=0;i<values.length;i++)map.put(i+1,new BigDecimal(values[i]));return map;}
    static RecAnalysis analyse(RecType type,List<Integer> ids,Integer anchor,String... weights) {
        var counts=BASKETS.count(ids,anchor);
        return RecommendationExplanation.describe(type,ids,RecommendationAnalysis.of(type,ids,anchor,counts,weights(weights),3,358),Map.of(),RecommendationExplanation.relation(counts));
    }
    static void same(String expected,BigDecimal actual){assertNotNull(actual);assertEquals(0,new BigDecimal(expected).compareTo(actual),"expected "+expected+" was "+actual);}

    @Test void crossSellLiftComparesTheMainProductWithTheRest() {
        var m=analyse(RecType.CROSS_SELL,List.of(1,2,3),1,"1","1","1").metrics();
        assertEquals(2,m.supportCount());assertEquals(10,m.totalTransactions());same("0.2",m.supportRatio());
        assertEquals(4,m.anchorSupportCount());assertEquals(3,m.restSupportCount());same("0.5",m.confidence());
        same("1.666667",m.lift()); // 2*10/(4*3)
        assertEquals(5,m.anySupportCount());same("0.4",m.bond());
    }
    @Test void bundleShowsTheLowestPairLiftAndNoDirection() {
        var m=analyse(RecType.BUNDLE,List.of(1,2,3),null,"1","1","1").metrics();
        assertNull(m.lift());assertNull(m.confidence());assertNull(m.anchorSupportCount());assertNull(m.restSupportCount());
        assertEquals(1,m.lowestPairLift().productA());assertEquals(3,m.lowestPairLift().productB());assertEquals(2,m.lowestPairLift().togetherCount());
        same("1.666667",m.lowestPairLift().lift()); // {1,3}: 2*10/(4*3); {1,2}: 3*10/(4*4)=1.875; {2,3}: 3*10/(4*3)=2.5
    }
    @ParameterizedTest @CsvSource({"1.01,HYBRID","1.00,BEHAVIOR"})
    void groupsBoughtTogetherAreLabelledByPriority(String weight,RecLabel label) {
        var analysis=analyse(RecType.FBT,List.of(1,2),null,"1",weight);
        assertEquals(label,analysis.label());assertTrue(analysis.metrics().coPurchaseEvidence());
        assertEquals(label==RecLabel.HYBRID?List.of(2):List.of(),analysis.metrics().priorityProductIds());
    }
    @ParameterizedTest @CsvSource({"1.5,BUSINESS","1,VALUE_ONLY"})
    void aSingleProductHasNoCoPurchaseEvidence(String weight,RecLabel label) {
        var analysis=analyse(RecType.BANNER,List.of(1),null,weight);
        assertEquals(label,analysis.label());assertFalse(analysis.metrics().coPurchaseEvidence());assertNull(analysis.metrics().lowestPairLift());
        same("1",analysis.metrics().bond());
    }
    @Test void coPurchaseNeedsTwoBasketsAndEveryPairAboveChance() {
        var once=new TransactionEvidence(List.of(Set.of(1,2),Set.of(3),Set.of(3)));
        assertEquals(RecLabel.VALUE_ONLY,RecommendationAnalysis.of(RecType.BANNER,List.of(1,2),null,once.count(List.of(1,2),null),weights("1","1"),1,1).label());
        // {1,2} lift is exactly 1: 2*8 = 4*4
        var chance=new TransactionEvidence(List.of(Set.of(1,2),Set.of(1,2),Set.of(1),Set.of(1),Set.of(2),Set.of(2),Set.of(3),Set.of(3)));
        assertEquals(RecLabel.VALUE_ONLY,RecommendationAnalysis.of(RecType.BUNDLE,List.of(1,2),null,chance.count(List.of(1,2),null),weights("1","1"),1,1).label());
    }
    @Test void sentencesUseTheRealNumbersAndNeverClaimACause() {
        // Fewer than 5 baskets: the counts are given, the lift is not. RecommendationExplanationTest covers 5 baskets and more.
        assertEquals(List.of("Bought together in 2 of 10 baskets (20%): 50% of the 4 baskets with the main product also held the other products.",
            "1 of 3 products is a priority product: Product 3 (reason: Not available)."),analyse(RecType.CROSS_SELL,List.of(1,2,3),1,"1","1","1.2").summary());
        assertEquals(List.of("These 3 products were bought together in 2 of 10 baskets (20%).","No priority product."),
            analyse(RecType.BUNDLE,List.of(1,2,3),null,"1","1","1").summary());
        assertEquals("These 2 products were bought together in 3 of 10 baskets (30%).",analyse(RecType.FBT,List.of(1,2),null,"1","1").summary().get(0));
        assertEquals(List.of("Number 3 of 358 mined groups by weighted value; one product alone gives no co-purchase evidence.","No priority product: high value only, check carefully."),
            analyse(RecType.BANNER,List.of(1),null,"1").summary());
        assertEquals("Number 3 of 358 mined groups by weighted value; its 2 products were bought together in 3 of 10 baskets (30%).",analyse(RecType.BANNER,List.of(1,2),null,"1","1").summary().get(0));
        for(var type:RecType.values()) {
            var text=String.join(" ",analyse(type,List.of(1,2),type==RecType.CROSS_SELL?1:null,"1","2").summary()).toLowerCase(Locale.ROOT);
            for(String cause:List.of("because","cause","leads to","makes customers","will buy"))assertFalse(text.contains(cause),text);
        }
    }
    @Test void missingEvidenceOrWeightGivesNoAnalysis() {
        assertNull(RecommendationAnalysis.of(RecType.BUNDLE,List.of(1,2),null,new TransactionEvidence(List.of()).count(List.of(1,2),null),weights("1","1"),1,1));
        assertNull(RecommendationAnalysis.of(RecType.BUNDLE,List.of(1,2),null,BASKETS.count(List.of(1,2),null),weights("1"),1,1));
    }
}
