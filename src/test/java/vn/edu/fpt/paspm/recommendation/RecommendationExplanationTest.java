package vn.edu.fpt.paspm.recommendation;

import static org.junit.jupiter.api.Assertions.*;
import static vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import vn.edu.fpt.paspm.recommendation.RecommendationExplanation.FrozenRow;
import vn.edu.fpt.paspm.utility.UtilityContracts.PrioritySource;
import vn.edu.fpt.paspm.utility.UtilityVersionedContracts;
import vn.edu.fpt.paspm.utility.UtilityVersionedContracts.*;

/** The sentences a Merchandiser reads, built from stored counts and the frozen snapshot. */
class RecommendationExplanationTest {
    private static final LocalDate DAY=LocalDate.of(2026,10,3);
    private static final int A=1,B=2,C=3,D=4;

    // ---- which products have priority, and why

    static FrozenV2 snapshot(String version,String alpha,String beta) {
        var config=new WeightV2(new BigDecimal(alpha),new BigDecimal(beta),new BigDecimal("0.5"),30,1,version);
        return new FrozenV2(config,null,new CoefficientsV2(config.alpha(),config.beta()),DAY,"F04_DATABASE_V1",6,"HALF_UP",2,"HALF_UP","PRODUCT_ID_V1","Asia/Ho_Chi_Minh",
            List.of(new SeasonCopy(7,"Tet 2027",DAY,DAY,new BigDecimal("0.7"),1,List.of(A,B))));
    }
    static FrozenV2 snapshot(){return snapshot(UtilityVersionedContracts.STOCK_VERSION,"0.6","0.4");}
    static FrozenRow row(int id,String name,String weight,PrioritySource source,String value,String season,Integer seasonId) {
        return new FrozenRow(id,name,new BigDecimal(weight),source==PrioritySource.STOCK?BigDecimal.ZERO:new BigDecimal(value),new BigDecimal(season),seasonId,source,new BigDecimal(value));
    }
    static String priority(RecProductPriority... products) {
        var byId=new HashMap<Integer,RecProductPriority>();var weights=new HashMap<Integer,BigDecimal>();
        for(var p:products){byId.put(p.productId(),p);weights.put(p.productId(),p.weight());}
        var ids=byId.keySet().stream().sorted().toList();var counts=baskets(10,20,40).count(List.of(A,B),null);
        var stored=RecommendationAnalysis.of(RecType.BUNDLE,ids,null,counts,weights,1,9);
        var summary=RecommendationExplanation.describe(RecType.BUNDLE,ids,stored,byId,RecommendationExplanation.relation(counts)).summary();
        return summary.get(summary.size()-1);
    }
    static final RecProductPriority PLAIN=RecommendationExplanation.product(row(B,"Tea","1.00",PrioritySource.STOCK,"0","0",null),snapshot());

    @Test void aSeasonOnlyProductNamesItsSeason() {
        var milk=RecommendationExplanation.product(row(A,"Milk","1.14",PrioritySource.STOCK,"0","0.7",7),snapshot());
        assertEquals(List.of(RecPriorityReason.SEASON),milk.reasons());assertEquals("Tet 2027",milk.seasonName());
        assertEquals("1 of 2 products is a priority product: Milk (season Tet 2027).",priority(milk,PLAIN));
    }
    @Test void anExpiryOnlyProductSaysExpiry() {
        var milk=RecommendationExplanation.product(row(A,"Milk","1.30",PrioritySource.EXPIRY,"1","0",null),snapshot());
        assertEquals(List.of(RecPriorityReason.EXPIRY),milk.reasons());assertNull(milk.seasonName());
        assertEquals("1 of 2 products is a priority product: Milk (expiry risk).",priority(milk,PLAIN));
    }
    @Test void aStockOnlyProductSaysStock() {
        var cable=RecommendationExplanation.product(row(A,"Cable","1.24",PrioritySource.STOCK,"0.8","0",null),snapshot());
        assertEquals(List.of(RecPriorityReason.STOCK),cable.reasons());
        assertEquals("1 of 2 products is a priority product: Cable (stock priority).",priority(cable,PLAIN));
    }
    @Test void everyReasonOfEveryProductIsGiven() {
        var milk=RecommendationExplanation.product(row(A,"Milk","1.44",PrioritySource.EXPIRY,"1","0.7",7),snapshot());
        var cable=RecommendationExplanation.product(row(B,"Cable","1.38",PrioritySource.STOCK,"0.8","0.7",7),snapshot());
        assertEquals(List.of(RecPriorityReason.EXPIRY,RecPriorityReason.SEASON),milk.reasons());
        assertEquals("2 of 2 products are priority products: Milk (expiry risk and season Tet 2027), Cable (stock priority and season Tet 2027).",priority(milk,cable));
    }
    @Test void aValueWithoutInfluenceOnTheWeightIsNoReason() {
        // beta = 0: the season is recorded but did not raise the weight.
        var milk=RecommendationExplanation.product(row(A,"Milk","1.50",PrioritySource.EXPIRY,"1","0.7",7),snapshot(UtilityVersionedContracts.STOCK_VERSION,"1","0"));
        assertEquals(List.of(RecPriorityReason.EXPIRY),milk.reasons());
        assertEquals(List.of(),PLAIN.reasons());
    }
    @Test void aSnapshotBeforeStockPriorityKnowsExpiryAndSeasonOnly() {
        var row=new FrozenRow(A,"Milk",new BigDecimal("1.44"),BigDecimal.ONE,new BigDecimal("0.7"),7,null,null);
        var milk=RecommendationExplanation.product(row,snapshot(UtilityVersionedContracts.V2,"0.6","0.4"));
        assertEquals(List.of(RecPriorityReason.EXPIRY,RecPriorityReason.SEASON),milk.reasons());assertEquals(PrioritySource.EXPIRY,milk.prioritySource());
        // The same gap in a snapshot that must record the source is not filled by a guess.
        assertNull(RecommendationExplanation.product(row,snapshot()).reasons());
    }
    @Test void oldDataWithoutTheReasonSaysNotAvailable() {
        var old=RecommendationExplanation.product(new FrozenRow(A,"Milk",new BigDecimal("1.2"),null,null,null,null,null),null);
        assertNull(old.reasons());assertNull(old.prioritySource());assertNull(old.seasonWeight());
        assertEquals("1 of 2 products is a priority product: Milk (reason: Not available).",priority(old,PLAIN));
        var unnamed=RecommendationExplanation.product(row(A,"Milk","1.14",PrioritySource.STOCK,"0","0.7",99),snapshot());
        assertNull(unnamed.seasonName());
        assertEquals("1 of 2 products is a priority product: Milk (season, name: Not available).",priority(unnamed,PLAIN));
        // The weight says priority, the parts do not: the reason stays open.
        assertNull(RecommendationExplanation.product(row(A,"Milk","1.14",PrioritySource.STOCK,"0","0",null),snapshot()).reasons());
    }

    // ---- fewer than five baskets, and lift below, at and above chance

    /** 100 baskets: `both` hold A and B, A is in 20 and B in `b` baskets. */
    static TransactionEvidence baskets(int both,int a,int b) {
        var all=new ArrayList<Set<Integer>>();
        for(int i=0;i<both;i++)all.add(Set.of(A,B));
        for(int i=both;i<a;i++)all.add(Set.of(A));
        for(int i=both;i<b;i++)all.add(Set.of(B));
        while(all.size()<100)all.add(Set.of(D));
        return new TransactionEvidence(all);
    }
    static RecAnalysis describe(RecType type,TransactionEvidence evidence,Integer anchor,Integer... ids) {
        var list=List.of(ids);var counts=evidence.count(list,anchor);
        var weights=new HashMap<Integer,BigDecimal>();var products=new HashMap<Integer,RecProductPriority>();
        for(int id:ids){weights.put(id,BigDecimal.ONE);products.put(id,RecommendationExplanation.product(row(id,"Product "+"ABCD".charAt(id-1),"1.00",PrioritySource.STOCK,"0","0",null),snapshot()));}
        return RecommendationExplanation.describe(type,list,RecommendationAnalysis.of(type,list,anchor,counts,weights,3,358),products,RecommendationExplanation.relation(counts));
    }
    @ParameterizedTest @CsvSource({"1,Only 1 basket. Check before you approve.","2,Only 2 baskets. Check before you approve.","4,Only 4 baskets. Check before you approve.","5,"})
    void fewBasketsWarnAndDoNotLeadWithTheLift(int both,String warning) {
        for(var type:List.of(RecType.BUNDLE,RecType.FBT,RecType.CROSS_SELL)) {
            var analysis=describe(type,baskets(both,10,10),type==RecType.CROSS_SELL?A:null,A,B);
            assertEquals(warning,analysis.warning(),type.name());
            assertEquals(warning==null,analysis.summary().get(0).contains("expected by chance"),analysis.summary().toString());
            assertTrue(analysis.summary().get(0).contains("in "+both+" of 100 baskets ("+both+"%)"),analysis.summary().toString());
            assertNotNull(analysis.metrics().lowestPairLift(),"the value itself stays available");
        }
        assertEquals(both<2?RecLabel.VALUE_ONLY:RecLabel.BEHAVIOR,describe(RecType.BUNDLE,baskets(both,10,10),null,A,B).label(),"the warning never changes a label");
    }
    @ParameterizedTest @CsvSource({"51,less often than expected by chance","50,as often as expected by chance","49,1.02 times as often as expected by chance","40,1.25 times as often as expected by chance"})
    void liftIsWordedFromExactCounts(int b,String text) {
        assertEquals("These 2 products were bought together in 10 of 100 baskets (10%), "+text+".",describe(RecType.BUNDLE,baskets(10,20,b),null,A,B).summary().get(0));
        assertEquals("Bought together in 10 of 100 baskets (10%): 50% of the 20 baskets with the main product also held the other product, "+text+".",
            describe(RecType.CROSS_SELL,baskets(10,20,b),A,A,B).summary().get(0));
    }
    @Test void aLiftThatRoundsToOneIsStillAboveOrBelow() {
        // 3,000 baskets, A 1,500 and B 1,501 or 1,499: lift 0.9993 and 1.0007 read 1 after rounding.
        for(var expected:Map.of(1501,"less often than expected by chance",1500,"as often as expected by chance",1499,"slightly more often than expected by chance").entrySet()) {
            int b=expected.getKey();var counts=new TransactionEvidence.Counts(3000,750,null,null,1500+b-750,new TransactionEvidence.PairCounts(A,B,750,1500,b));
            var stored=RecommendationAnalysis.of(RecType.FBT,List.of(A,B),null,counts,Map.of(A,BigDecimal.ONE,B,BigDecimal.ONE),1,1);
            assertEquals("These 2 products were bought together in 750 of 3,000 baskets (25%), "+expected.getValue()+".",
                RecommendationExplanation.describe(RecType.FBT,List.of(A,B),stored,Map.of(),RecommendationExplanation.relation(counts)).summary().get(0));
        }
    }
    @Test void aStoredLiftOfOneIsDecidedByTheCountsOnly() {
        // Six decimals cannot separate these from 1; without the counts the answer stays open instead of a guess.
        var counts=new TransactionEvidence.Counts(4000,1000,null,null,3000,new TransactionEvidence.PairCounts(A,B,1000,2000,2000));
        var below=new TransactionEvidence.Counts(4004,1000,null,null,3002,new TransactionEvidence.PairCounts(A,B,1000,2001,2001));
        for(var c:List.of(counts,below)) {
            var stored=RecommendationAnalysis.of(RecType.FBT,List.of(A,B),null,c,Map.of(A,BigDecimal.ONE,B,BigDecimal.ONE),1,1);
            assertTrue(RecommendationExplanation.needsPairCounts(stored.metrics()));
        }
        assertEquals(0,RecommendationExplanation.relation(counts));assertEquals(-1,RecommendationExplanation.relation(below));
        var stored=RecommendationAnalysis.of(RecType.FBT,List.of(A,B),null,counts,Map.of(A,BigDecimal.ONE,B,BigDecimal.ONE),1,1);
        assertTrue(RecommendationExplanation.describe(RecType.FBT,List.of(A,B),stored,Map.of(),null).summary().get(0).endsWith(", not more often than expected by chance."));
    }

    // ---- the weakest pair

    /** 100 baskets: 10 with A, B and C, 10 with A only, 40 with B only, 40 with D only. */
    static TransactionEvidence weakPair() {
        var all=new ArrayList<Set<Integer>>();
        for(int i=0;i<10;i++){all.add(Set.of(A,B,C));all.add(Set.of(A));}
        for(int i=0;i<40;i++){all.add(Set.of(B));all.add(Set.of(D));}
        return new TransactionEvidence(all);
    }
    @Test void theWeakestPairIsNamedWhenItDecidesTheLabel() {
        var analysis=describe(RecType.CROSS_SELL,weakPair(),C,A,B,C);
        assertEquals(RecLabel.VALUE_ONLY,analysis.label());assertEquals(0,BigDecimal.TEN.compareTo(analysis.metrics().lift()));
        assertEquals(List.of("Bought together in 10 of 100 baskets (10%): 100% of the 10 baskets with the main product also held the other products, 10 times as often as expected by chance.",
            "But Product A and Product B are not bought together more often than chance.","No priority product: high value only, check carefully."),analysis.summary());
        assertEquals("But Product A and Product B are not bought together more often than chance.",describe(RecType.BANNER,weakPair(),null,A,B,C).summary().get(1));
    }
    @Test void theWeakestPairIsNotNamedWhenItDoesNotDecide() {
        var above=describe(RecType.CROSS_SELL,weakPair(),C,A,C);
        assertEquals(RecLabel.BEHAVIOR,above.label());assertEquals(2,above.summary().size());
        assertEquals(RecLabel.VALUE_ONLY,describe(RecType.CROSS_SELL,baskets(1,50,50),A,A,B).label());
        assertEquals(2,describe(RecType.CROSS_SELL,baskets(1,50,50),A,A,B).summary().size(),"one basket decides here, not the pair");
    }
    @Test void aLargerGroupSaysWhatHoldsForEveryPair() {
        var all=new ArrayList<Set<Integer>>();for(int i=0;i<10;i++)all.add(Set.of(A,B,C));for(int i=0;i<10;i++)all.add(Set.of(A));while(all.size()<100)all.add(Set.of(D));
        assertEquals("These 3 products were bought together in 10 of 100 baskets (10%). Every two of them were bought together at least 5 times as often as expected by chance.",
            describe(RecType.BUNDLE,new TransactionEvidence(all),null,A,B,C).summary().get(0));
    }
    @Test void cardsUseNoTechnicalWords() {
        for(var type:RecType.values())for(var analysis:List.of(describe(type,weakPair(),type==RecType.CROSS_SELL?C:null,A,B,C),describe(type,baskets(10,20,40),type==RecType.CROSS_SELL?A:null,A,B))) {
            String text=String.join(" ",analysis.summary()).toLowerCase(Locale.ROOT);
            for(String word:List.of("lift","bond","weakest pair","priority weight","above 1"))assertFalse(text.contains(word),text);
        }
    }
}
