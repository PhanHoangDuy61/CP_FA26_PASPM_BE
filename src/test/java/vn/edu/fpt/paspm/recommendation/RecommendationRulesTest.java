package vn.edu.fpt.paspm.recommendation;
import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import vn.edu.fpt.paspm.mining.*;
import vn.edu.fpt.paspm.utility.UtilityMatrixContracts.SnapshotView;
import static vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;

class RecommendationRulesTest {
    RecommendationRules rules=new RecommendationRules();
    static String reason(RecommendationRules.Result result){assertTrue(result.candidates().isEmpty(),result.toString());return result.skipped().get(0).reason();}
    /** Each given basket repeated {@code times}, then {@code others} baskets without those products. */
    static TransactionEvidence baskets(int times,int others,Set<Integer> basket) {
        var all=new ArrayList<Set<Integer>>(Collections.nCopies(times,basket));all.addAll(Collections.nCopies(others,Set.of(99)));return new TransactionEvidence(all);
    }
    @SafeVarargs static TransactionEvidence baskets(int times,Set<Integer>... baskets) {
        var all=new ArrayList<Set<Integer>>();for(var basket:baskets)all.addAll(Collections.nCopies(times,basket));return new TransactionEvidence(all);
    }
    FrozenEvidenceReader.Source source(TransactionEvidence evidence) {return source(evidence,List.of());}
    FrozenEvidenceReader.Source source(TransactionEvidence evidence,List<FrozenEvidenceReader.SourcePattern> patterns) {
        var run=new MiningContracts.RunView(9,4,7,3,MiningEngine.Algorithm.HUI_MINER,1,"test","COMPLETED",1,"a".repeat(64),MiningInputBuilder.VERSION,null,null,null,null,"test","test",null,1,null,null);
        var snapshot=new SnapshotView(3,7,1,LocalDate.now(),LocalDate.now(),LocalDate.now(),null,"a".repeat(64),"b".repeat(64),BigDecimal.TEN,6,"READY",Instant.EPOCH,List.of());
        return new FrozenEvidenceReader.Source(run,snapshot,"ABSOLUTE",BigDecimal.ONE,BigDecimal.ONE,"a".repeat(64),patterns,evidence,Map.of());
    }
    RecPolicy policy(int max,int count,String ratio,String confidence){return new RecPolicy(1,max,count,new BigDecimal(ratio),new BigDecimal(confidence),1,RecommendationPolicyService.RULE_VERSION,20);}
    FrozenEvidenceReader.SourcePattern pattern(List<Integer> ids){return new FrozenEvidenceReader.SourcePattern(1,ids,BigDecimal.TEN,10,ids.size());}
    TransactionEvidence fixture(){return new TransactionEvidence(List.of(Set.of(1,2),Set.of(1,2),Set.of(1),Set.of(2),Set.of(2),Set.of(3)));}
    @Test void confidenceQualificationDoesNotRoundTwoThirdsUpToThreshold() {
        var fixture=new TransactionEvidence(List.of(Set.of(1,2),Set.of(1,2),Set.of(1),Set.of(2),Set.of(2),Set.of(3),Set.of(3)));
        var result=rules.apply(source(fixture),pattern(List.of(1,2)),List.of(RecType.CROSS_SELL),policy(4,2,"0.05","0.666667"));
        assertTrue(result.candidates().isEmpty());assertEquals(2,result.skipped().size());
        var accepted=rules.apply(source(fixture),pattern(List.of(1,2)),List.of(RecType.CROSS_SELL),policy(4,2,"0.05","0.666666"));
        assertEquals(1,accepted.candidates().size());assertEquals(1,accepted.candidates().get(0).anchor());
    }
    @Test void fbtUsesBothExactCountAndRatioAndInclusiveBoundary() {
        assertEquals(1,rules.apply(source(fixture()),pattern(List.of(1,2)),List.of(RecType.FBT),policy(4,2,"0.333333","0.5")).candidates().size());
        assertTrue(rules.apply(source(fixture()),pattern(List.of(1,2)),List.of(RecType.FBT),policy(4,2,"0.333334","0.5")).candidates().isEmpty());
        assertTrue(rules.apply(source(fixture()),pattern(List.of(1,2)),List.of(RecType.FBT),policy(4,3,"0","0.5")).candidates().isEmpty());
    }
    @Test void bundleUsesFullPatternAndApprovedMaximumWhileBannerAllowsSingleton() {
        var evidence=baskets(2,Set.of(1,2,3,4,5));
        assertEquals(1,rules.apply(source(evidence),pattern(List.of(1,2,3,4)),List.of(RecType.BUNDLE),policy(4,2,"0.05","0.5")).candidates().size());
        assertEquals("BUNDLE_EXCEEDS_MAX_SIZE",reason(rules.apply(source(evidence),pattern(List.of(1,2,3,4,5)),List.of(RecType.BUNDLE),policy(4,2,"0.05","0.5"))));
        var single=rules.apply(source(evidence),pattern(List.of(1)),List.of(RecType.BANNER,RecType.BUNDLE,RecType.FBT,RecType.CROSS_SELL),policy(4,2,"0.05","0.5"));
        assertEquals(RecType.BANNER,single.candidates().get(0).type());assertEquals(1,single.candidates().size());assertEquals(3,single.skipped().size());
        assertTrue(single.skipped().stream().allMatch(s->s.reason().equals("PATTERN_REQUIRES_AT_LEAST_TWO_PRODUCTS")));
    }
    @Test void bundleNeedsTheMinimumSupportCount() {
        assertEquals("SUPPORT_POLICY_NOT_MET",reason(rules.apply(source(baskets(1,Set.of(1,2),Set.of(3))),pattern(List.of(1,2)),List.of(RecType.BUNDLE),policy(4,2,"0.01","0.5"))));
        assertEquals(1,rules.apply(source(baskets(2,Set.of(1,2),Set.of(3))),pattern(List.of(1,2)),List.of(RecType.BUNDLE),policy(4,2,"0.01","0.5")).candidates().size());
    }
    @Test void fbtAcceptsExactlyOnePercentAndRejectsJustBelow() {
        // 2 of 200 baskets = 1%; 2 of 201 = 0.995%, which a rounded 1.00% would let through.
        assertEquals(1,rules.apply(source(baskets(2,198,Set.of(1,2))),pattern(List.of(1,2)),List.of(RecType.FBT),policy(4,2,"0.01","0.5")).candidates().size());
        assertEquals("SUPPORT_POLICY_NOT_MET",reason(rules.apply(source(baskets(2,199,Set.of(1,2))),pattern(List.of(1,2)),List.of(RecType.FBT),policy(4,2,"0.01","0.5"))));
        assertEquals("SUPPORT_POLICY_NOT_MET",reason(rules.apply(source(baskets(1,9,Set.of(1,2))),pattern(List.of(1,2)),List.of(RecType.FBT),policy(4,2,"0.01","0.5"))));
    }
    @Test void crossSellNeedsSupportCountAndLiftAboveOne() {
        // sup(1,2)=2, sup(1)=4, sup(2)=2+x, N baskets: lift = 2N / (4 * sup(2)).
        var atOne=new TransactionEvidence(List.of(Set.of(1,2),Set.of(1,2),Set.of(1),Set.of(1),Set.of(2),Set.of(3),Set.of(3),Set.of(2)));
        // N=8, sup(2)=4: 2*8 = 4*4, lift is exactly 1
        var skipped=rules.apply(source(atOne),pattern(List.of(1,2)),List.of(RecType.CROSS_SELL),policy(4,2,"0.01","0.5"));
        assertTrue(skipped.candidates().isEmpty());assertTrue(skipped.skipped().stream().allMatch(s->s.reason().equals("LIFT_NOT_ABOVE_ONE")),skipped.toString());
        // One more basket without them: 2*9 = 18 > 16
        var above=new ArrayList<>(List.of(Set.of(1,2),Set.of(1,2),Set.of(1),Set.of(1),Set.of(2),Set.of(3),Set.of(3),Set.of(2)));above.add(Set.of(3));
        assertEquals(2,rules.apply(source(new TransactionEvidence(above)),pattern(List.of(1,2)),List.of(RecType.CROSS_SELL),policy(4,2,"0.01","0.5")).candidates().size());
        var once=rules.apply(source(baskets(1,9,Set.of(1,2))),pattern(List.of(1,2)),List.of(RecType.CROSS_SELL),policy(4,2,"0.01","0.5"));
        assertTrue(once.candidates().isEmpty());assertEquals(2,once.skipped().size());assertEquals("SUPPORT_POLICY_NOT_MET",reason(once));
    }
    @Test void crossSellLiftComparesTheMainProductWithTheWholeRest() {
        // Main product 1, rest {2,3}: the rest is always together, sup(rest)=2, sup(1)=2, N=4 -> lift 2.
        var evidence=new TransactionEvidence(List.of(Set.of(1,2,3),Set.of(1,2,3),Set.of(4),Set.of(4)));
        assertEquals(3,rules.apply(source(evidence),pattern(List.of(1,2,3)),List.of(RecType.CROSS_SELL),policy(4,2,"0.01","0.5")).candidates().size());
    }
    @Test void bannerKeepsTheFirstTwentyGroupsOfTheRun() {
        var patterns=new ArrayList<FrozenEvidenceReader.SourcePattern>();
        for(int i=1;i<=21;i++)patterns.add(new FrozenEvidenceReader.SourcePattern(i,List.of(i),BigDecimal.valueOf(100-i),1,1));
        var source=source(baskets(1,Set.of(1)),patterns);var policy=policy(4,2,"0.01","0.5");
        assertEquals(1,rules.apply(source,patterns.get(19),List.of(RecType.BANNER),policy).candidates().size());
        assertEquals("BANNER_BELOW_TOP_N",reason(rules.apply(source,patterns.get(20),List.of(RecType.BANNER),policy)));
        var wider=new RecPolicy(2,4,2,new BigDecimal("0.01"),new BigDecimal("0.5"),1,RecommendationPolicyService.RULE_VERSION,21);
        assertEquals(1,rules.apply(source,patterns.get(20),List.of(RecType.BANNER),wider).candidates().size());
    }
    @Test void groupsWithEqualUtilityKeepOneFixedOrderAtTheBannerLimit() {
        var patterns=new ArrayList<FrozenEvidenceReader.SourcePattern>();
        for(int i=21;i>=1;i--)patterns.add(new FrozenEvidenceReader.SourcePattern(i,List.of(i),BigDecimal.TEN,1,1));
        var source=source(baskets(1,Set.of(1)),patterns);
        var kept=patterns.stream().filter(p->!rules.apply(source,p,List.of(RecType.BANNER),policy(4,2,"0.01","0.5")).candidates().isEmpty()).count();
        assertEquals(20,kept,"a tie never lets a 21st group in");
        assertTrue(rules.apply(source,patterns.get(0),List.of(RecType.BANNER),policy(4,2,"0.01","0.5")).candidates().isEmpty(),"product 21 is the last by product key");
    }
    @Test void missingEvidenceNeverClaimsCrossSellOrFrequentlyBoughtTogether() {
        var result=rules.apply(source(new TransactionEvidence(List.of())),pattern(List.of(1,2)),List.of(RecType.CROSS_SELL,RecType.FBT,RecType.BUNDLE),policy(4,2,"0.05","0.5"));
        assertTrue(result.candidates().isEmpty());assertEquals(4,result.skipped().size());assertTrue(result.skipped().stream().allMatch(s->s.reason().equals("TRANSACTION_EVIDENCE_UNAVAILABLE")));
    }
}
