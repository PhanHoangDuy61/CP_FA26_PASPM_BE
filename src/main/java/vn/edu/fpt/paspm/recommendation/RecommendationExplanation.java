package vn.edu.fpt.paspm.recommendation;

import java.math.*;
import java.util.*;
import java.util.stream.Collectors;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;
import vn.edu.fpt.paspm.utility.UtilityContracts.PrioritySource;
import vn.edu.fpt.paspm.utility.UtilityVersionedContracts;
import vn.edu.fpt.paspm.utility.UtilityVersionedContracts.*;

/**
 * Words a stored analysis for a Merchandiser, at every read (DEC-20261228-19). It never changes a label, a rule or a stored value,
 * and what the frozen data does not tell is "Not available".
 */
final class RecommendationExplanation {
    /** Team default. Fewer baskets give a warning and no lift in the sentence; no rule uses this number. */
    static final int FEW_BASKETS=5;
    private static final String NOT_AVAILABLE="Not available",CHANCE=" than expected by chance";
    private RecommendationExplanation() {}

    /** The frozen matrix values of one product; they are equal in every basket of its snapshot. */
    record FrozenRow(int productId,String name,BigDecimal weight,BigDecimal expiryRisk,BigDecimal seasonWeight,Integer seasonId,PrioritySource prioritySource,BigDecimal priorityValue) {}

    /** W = 1 + lambda * (alpha * U + beta * M): a part is a reason when it added something. */
    static RecProductPriority product(FrozenRow row,FrozenSettings settings) {
        var frozen=settings instanceof FrozenV2 v2?v2:null;var source=row.prioritySource();var value=row.priorityValue();
        // Before the stock priority existed, U was the expiry risk of every product.
        if(source==null&&frozen!=null&&row.expiryRisk()!=null&&UtilityVersionedContracts.V2.equals(frozen.config().scoringVersion())) {source=PrioritySource.EXPIRY;value=row.expiryRisk();}
        String season=frozen==null||row.seasonId()==null||frozen.seasons()==null?null:frozen.seasons().stream().filter(s->s.seasonId()==row.seasonId()).map(SeasonCopy::name).findFirst().orElse(null);
        return new RecProductPriority(row.productId(),row.name(),row.weight(),source,value,row.seasonWeight(),season,reasons(row,frozen,source,value));
    }
    private static List<RecPriorityReason> reasons(FrozenRow row,FrozenV2 frozen,PrioritySource source,BigDecimal value) {
        if(frozen==null||row.weight()==null||source==null||value==null||row.seasonWeight()==null)return null;
        if(row.weight().compareTo(BigDecimal.ONE)<=0)return List.of();
        var reasons=new ArrayList<RecPriorityReason>();
        if(value.signum()>0&&frozen.config().alpha().signum()>0)reasons.add(source==PrioritySource.EXPIRY?RecPriorityReason.EXPIRY:RecPriorityReason.STOCK);
        if(row.seasonWeight().signum()>0&&frozen.config().beta().signum()>0)reasons.add(RecPriorityReason.SEASON);
        return reasons.isEmpty()?null:List.copyOf(reasons);
    }

    /** Below 0, 0 or above 0: the lowest pair compared with chance, from exact counts. */
    static Integer relation(TransactionEvidence.Counts counts) {
        var pair=counts.lowestPair();return pair==null?null:Long.compare((long)pair.together()*counts.total(),(long)pair.supportA()*pair.supportB());
    }
    /** The stored pair lift has six decimals. Only when it reads exactly 1 can it hide a side, and co-purchase evidence proves "above". */
    static boolean needsPairCounts(RecMetrics m) {
        return m.lowestPairLift()!=null&&!m.coPurchaseEvidence()&&m.lowestPairLift().lift().compareTo(BigDecimal.ONE)==0;
    }
    private static Integer pairRelation(RecMetrics m,Integer exact) {
        if(m.lowestPairLift()==null||needsPairCounts(m))return exact;
        return m.coPurchaseEvidence()?Integer.valueOf(1):Integer.valueOf(m.lowestPairLift().lift().compareTo(BigDecimal.ONE));
    }

    /** @param exactPairRelation needed only when {@link #needsPairCounts} says so; null then means the counts are gone */
    static RecAnalysis describe(RecType type,List<Integer> ids,RecAnalysis stored,Map<Integer,RecProductPriority> known,Integer exactPairRelation) {
        var m=stored.metrics();int size=ids.size();var relation=pairRelation(m,exactPairRelation);
        var products=ids.stream().map(id->known.containsKey(id)?known.get(id):new RecProductPriority(id,null,null,null,null,null,null,null)).toList();
        var byId=products.stream().collect(Collectors.toMap(RecProductPriority::productId,p->p,(a,b)->a));
        boolean few=m.supportCount()<FEW_BASKETS;var sentences=new ArrayList<String>();
        sentences.add(purchase(type,size,m,few,relation));
        // With enough baskets only the lowest pair can still refuse the evidence. A pair alone has said so in its own sentence.
        if(!m.coPurchaseEvidence()&&m.lowestPairLift()!=null&&m.supportCount()>=RecommendationAnalysis.LABEL_MIN_SUPPORT&&(size>2||type==RecType.BANNER||few))
            sentences.add("But "+name(byId,m.lowestPairLift().productA())+" and "+name(byId,m.lowestPairLift().productB())+" are not bought together more often than chance.");
        sentences.add(priority(stored.label(),size,m.priorityProductIds(),byId));
        return new RecAnalysis(stored.label(),m,List.copyOf(sentences),few?"Only "+number(m.supportCount())+(m.supportCount()==1?" basket":" baskets")+". Check before you approve.":null,products);
    }
    private static String purchase(RecType type,int size,RecMetrics m,boolean few,Integer relation) {
        String baskets="in "+number(m.supportCount())+" of "+number(m.totalTransactions())+" baskets ("+percent(m.supportCount(),m.totalTransactions())+")";
        if(type==RecType.BANNER) {
            String rank="Number "+number(m.utilityRank())+" of "+number(m.runGroupCount())+" mined groups by weighted value; ";
            return rank+(size==1?"one product alone gives no co-purchase evidence.":"its "+size+" products were bought together "+baskets+".");
        }
        if(type==RecType.CROSS_SELL) {
            int exact=Long.compare((long)m.supportCount()*m.totalTransactions(),(long)m.anchorSupportCount()*m.restSupportCount());
            return "Bought together "+baskets+": "+percent(m.supportCount(),m.anchorSupportCount())+" of the "+number(m.anchorSupportCount())
                +(m.anchorSupportCount()==1?" basket":" baskets")+" with the main product also held "+(size==2?"the other product":"the other products")+(few?"":", "+times(m.lift(),exact))+".";
        }
        String together="These "+size+" products were bought together "+baskets;
        if(few||size>2&&!m.coPurchaseEvidence())return together+".";
        var lift=m.lowestPairLift().lift();
        return size==2?together+", "+times(lift,relation)+".":together+". Every two of them were bought together "+(readsOne(lift)?"":"at least ")+times(lift,relation)+".";
    }
    private static String priority(RecLabel label,int size,List<Integer> ids,Map<Integer,RecProductPriority> products) {
        if(ids.isEmpty())return "No priority product"+(label==RecLabel.VALUE_ONLY?": high value only, check carefully.":".");
        return ids.size()+" of "+size+(size==1?" product ":" products ")+(ids.size()==1?"is a priority product: ":"are priority products: ")
            +ids.stream().map(id->name(products,id)+" ("+reason(products.get(id))+")").collect(Collectors.joining(", "))+".";
    }
    private static String reason(RecProductPriority product) {
        if(product==null||product.reasons()==null||product.reasons().isEmpty())return "reason: "+NOT_AVAILABLE;
        return product.reasons().stream().map(reason->switch(reason) {
            case EXPIRY->"expiry risk";
            case STOCK->"stock priority";
            case SEASON->product.seasonName()==null?"season, name: "+NOT_AVAILABLE:"season "+product.seasonName();
        }).collect(Collectors.joining(" and "));
    }
    private static String name(Map<Integer,RecProductPriority> products,int id) {
        var product=products.get(id);return product==null||product.name()==null||product.name().isBlank()?"Product "+id:product.name();
    }
    /** The side comes from exact counts; the number is only for reading. */
    private static String times(BigDecimal lift,Integer relation) {
        if(relation==null)return "not more often"+CHANCE;
        if(relation==0)return "as often as expected by chance";
        if(relation<0)return "less often"+CHANCE;
        return readsOne(lift)?"slightly more often"+CHANCE:rounded(lift).toPlainString()+" times as often as expected by chance";
    }
    private static BigDecimal rounded(BigDecimal lift){return lift.setScale(2,RoundingMode.HALF_UP).stripTrailingZeros();}
    private static boolean readsOne(BigDecimal lift){return rounded(lift).compareTo(BigDecimal.ONE)==0;}
    private static String percent(int part,int whole) {
        var value=BigDecimal.valueOf(part*100L).divide(BigDecimal.valueOf(whole),6,RoundingMode.HALF_UP);
        return value.setScale(value.compareTo(BigDecimal.ONE)<0?2:1,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()+"%";
    }
    private static String number(int value){return String.format(Locale.US,"%,d",value);}
}
