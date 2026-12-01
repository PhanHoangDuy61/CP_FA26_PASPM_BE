package vn.edu.fpt.paspm.recommendation;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.IntFunction;
import org.springframework.stereotype.Service;
import vn.edu.fpt.paspm.catalog.inventory.BatchExpiryRules;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.mining.MiningInputBuilder;
import vn.edu.fpt.paspm.utility.*;
import vn.edu.fpt.paspm.recommendation.RecommendationVersionedContracts.*;
import static vn.edu.fpt.paspm.recommendation.RecommendationContracts.*;

/**
 * Current F02 sellability, deliberately independent of historical stock/Weight. W2: expiryPriorityScore is the
 * current U_expiry; the fingerprint covers batch push days and no longer the removed product push-day threshold, so an older
 * recommendation reports inventoryChanged=true once after the upgrade (accepted).
 */
@Service
public class ProductEligibilityService {
    private final UtilityProductRepository products;private final ExpiryRiskCalculator risk;private final UtilityTimeZone timeZone;
    private final UtilitySettingsRepository settings;
    public ProductEligibilityService(UtilityProductRepository products,ExpiryRiskCalculator risk,UtilityTimeZone timeZone,UtilitySettingsRepository settings){
        this.products=products;this.risk=risk;this.timeZone=timeZone;this.settings=settings;
    }
    public EligibilityV2 check(int store,List<Integer> ids,RecPolicy policy) {
        return check(store,ids,policy.minimumSellableQuantity());
    }
    public EligibilityV2 checkForLayout(int store,List<Integer> ids) {
        return check(store,ids,1);
    }
    private record SalesWindow(LocalDate date,int days,Instant from,Instant to) {}

    private SalesWindow salesWindow(int store) {
        var date=timeZone.today();
        int days=settings.config(store,false).salesWindowDays();
        return new SalesWindow(date,days,date.minusDays(days-1L).atStartOfDay(timeZone.zone()).toInstant(),
            date.plusDays(1).atStartOfDay(timeZone.zone()).toInstant());
    }

    BiFunction<List<Integer>,RecPolicy,EligibilityV2> forList(int store,Collection<Integer> ids) {
        var window=salesWindow(store);
        var facts=products.riskFacts(store,ids,window.from(),window.to());
        return (candidateIds,policy)->evaluate(candidateIds,policy.minimumSellableQuantity(),window,Instant.now(),facts::get);
    }

    private EligibilityV2 check(int store,List<Integer> ids,int minimumSellableQuantity) {
        var checkedAt=Instant.now();
        var window=salesWindow(store);
        return evaluate(ids,minimumSellableQuantity,window,checkedAt,id->{
            UtilityProductRepository.Product product;
            try { product=products.product(store,id); }
            catch(ApiException e) {
                if(e.status()!=404)throw e;
                return null;
            }
            return new UtilityProductRepository.RiskFacts(product,products.riskBatches(store,id),
                products.unitsSold(store,id,window.from(),window.to()));
        });
    }

    private EligibilityV2 evaluate(List<Integer> ids,int minimumSellableQuantity,SalesWindow window,Instant checkedAt,
                                  IntFunction<UtilityProductRepository.RiskFacts> findFacts) {
        var date=window.date();
        var results=new ArrayList<ProductEligibilityV2>();
        var warnings=new ArrayList<String>();
        var fingerprint=new StringBuilder(UtilityVersionedContracts.V2+"|"+date+"|"+minimumSellableQuantity);EligibilityStatus overall=EligibilityStatus.ELIGIBLE;
        for(int id:ids) {
            var facts=findFacts.apply(id);
            if(facts==null){
                results.add(new ProductEligibilityV2(id,"UNAVAILABLE",0,EligibilityStatus.INELIGIBLE,null,"UNAVAILABLE",List.of("Product unavailable")));
                overall=EligibilityStatus.INELIGIBLE;fingerprint.append('|').append(id).append(":UNAVAILABLE");continue;
            }
            var product=facts.product();
            var batches=facts.batches();long sellable=0;boolean missing=false;
            fingerprint.append('|').append(id).append(':').append(product.status()).append(':').append(product.requiresExpiry());
            for(var batch:batches) {
                fingerprint.append('|').append(batch.batchId()).append(':').append(batch.status()).append(':').append(batch.remainingQuantity()).append(':').append(batch.expiryDate()).append(':').append(batch.pushDay());
                if(!"ACTIVE".equals(batch.status())||batch.remainingQuantity()<=0)continue;
                if(product.requiresExpiry()&&batch.expiryDate()==null){missing=true;continue;}
                if(!BatchExpiryRules.isExpired(batch.expiryDate(),date))sellable+=batch.remainingQuantity();
            }
            var score=risk.calculate(product.requiresExpiry(),"ACTIVE".equals(product.status())?batches:List.of(),date,window.days(),facts.unitsSold());
            var messages=new ArrayList<String>();EligibilityStatus status;
            if(!"ACTIVE".equals(product.status())){status=EligibilityStatus.INELIGIBLE;messages.add("Product inactive");}
            else if(missing){status=EligibilityStatus.NEEDS_RECHECK;messages.add("Missing required batch expiry metadata");}
            else if(sellable<minimumSellableQuantity){status=EligibilityStatus.INELIGIBLE;messages.add("Insufficient current sellable inventory");}
            else status=EligibilityStatus.ELIGIBLE;
            if(!score.batchesMissingPushDay().isEmpty())messages.add("Batches "+score.batchesMissingPushDay()+" have no push day");
            if(status==EligibilityStatus.INELIGIBLE||overall==EligibilityStatus.INELIGIBLE)overall=EligibilityStatus.INELIGIBLE;
            else if(status==EligibilityStatus.NEEDS_RECHECK)overall=EligibilityStatus.NEEDS_RECHECK;
            for(String message:messages)warnings.add("Product "+id+": "+message);
            results.add(new ProductEligibilityV2(id,product.status(),sellable,status,score.score(),score.status(),List.copyOf(messages)));
        }
        return new EligibilityV2(UtilityVersionedContracts.V2,overall,List.copyOf(results),checkedAt,date,timeZone.id(),List.copyOf(warnings),MiningInputBuilder.sha(fingerprint.toString()));
    }
}
