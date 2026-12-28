package vn.edu.fpt.paspm.recommendation;

import vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;

/** The present policy and the stored analyses, read once per request, to tell how a stored recommendation stands today. */
record RuleView(RecPolicy policy,RecommendationRepository.Analyses stored) {
    RecAnalysis analysis(long id){var row=stored.rows().get(id);return row==null?null:row.analysis();}
    /** The review that counts for the whole group, or null when no copy was reviewed. */
    RecGroupDecision decision(long id){var row=stored.rows().get(id);return row==null?null:stored.decisions().get(row.group());}
    /** Equal for all copies of one group; a recommendation without analysis stands alone. */
    String group(long id){var row=stored.rows().get(id);return row==null?"id:"+id:row.group();}
    RecRuleCheck check(long id,RecType type,int size,ReviewStatus status,String ruleVersion,long policyVersion) {
        boolean older=!policy.ruleVersion().equals(ruleVersion)||policy.version()!=policyVersion;
        var analysis=analysis(id);if(analysis==null)return new RecRuleCheck(older,null,null,false);
        String unmet=RecommendationRules.rejection(type,size,RecommendationAnalysis.counts(analysis.metrics()),analysis.metrics().utilityRank(),policy);
        var decision=decision(id);if(decision!=null&&decision.recommendationId()==id)decision=null;
        return new RecRuleCheck(older,unmet,decision,status==ReviewStatus.PENDING_REVIEW&&(unmet!=null||decision!=null));
    }
}
