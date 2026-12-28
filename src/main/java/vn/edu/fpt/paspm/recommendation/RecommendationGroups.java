package vn.edu.fpt.paspm.recommendation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import vn.edu.fpt.paspm.mining.MiningInputBuilder;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;

/**
 * DEC-20261228-01: one group = same frozen data and threshold + type + product set + anchor. The policy version and the rule version
 * are not part of it, so a new policy never copies a group or brings back a rejected one.
 */
final class RecommendationGroups {
    /** A stored recommendation with only what is needed to recognise its group. */
    record Copy(long id,String identity,RecType type,String key,Integer anchor,BigDecimal utility,String ruleVersion,long policyVersion,
        ReviewStatus status,Instant reviewedAt,Long reviewEvent,boolean analysed) {}
    private static final Comparator<Copy> BY_REVIEW=Comparator.comparing(Copy::reviewedAt,Comparator.nullsFirst(Comparator.naturalOrder()))
        .thenComparing(Copy::reviewEvent,Comparator.nullsFirst(Comparator.naturalOrder())).thenComparingLong(Copy::id);
    private final String data;private final Map<String,List<Copy>> copies=new HashMap<>();private final Set<Long> recognised=new HashSet<>();

    RecommendationGroups(FrozenEvidenceReader.Source source,Collection<Copy> stored) {
        data=source.snapshot().snapshotId()+"|"+source.inputHash()+"|"+source.run().minUtilSpmf();
        for(var copy:stored) {
            String identity=identity(copy.type(),copy.key(),copy.anchor(),copy.utility());
            if(copy.identity().equals(identity)||copy.identity().equals(before20261228(copy))) {
                copies.computeIfAbsent(identity,ignored->new ArrayList<>()).add(copy);recognised.add(copy.id());
            }
        }
    }
    boolean recognises(long id){return recognised.contains(id);}
    String identity(RecType type,String key,Integer anchor,BigDecimal utility) {
        return MiningInputBuilder.sha("REC_GROUP_V2|"+data+"|"+plain(utility)+"|"+key+"|"+type+"|"+anchor);
    }
    /** The identity stored before DEC-20261228-01, rebuilt from the versions kept on the row. */
    private String before20261228(Copy copy) {
        return MiningInputBuilder.sha(data+"|"+plain(copy.utility())+"|"+copy.ruleVersion()+"|"+copy.policyVersion()+"|"+copy.key()+"|"+copy.type()+"|"+copy.anchor());
    }
    /** The copy that speaks for the group: the latest review decides; copies without a review never override one. */
    Copy deciding(String identity) {
        return copies.getOrDefault(identity,List.of()).stream().max(BY_REVIEW).orElse(null);
    }
    private static String plain(BigDecimal value){return value.stripTrailingZeros().toPlainString();}
}
