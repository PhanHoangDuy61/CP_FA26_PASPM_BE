package vn.edu.fpt.paspm.utility;

import java.math.BigDecimal;
import vn.edu.fpt.paspm.catalog.inventory.BatchExpiryRules;
import vn.edu.fpt.paspm.utility.UtilityContracts.PrioritySource;
import java.time.LocalDate;
import java.util.*;
import org.springframework.stereotype.Service;
import vn.edu.fpt.paspm.utility.UtilityVersionedContracts.*;

/**
 * Single W2_EXPIRY_SEASON_V1 calculation path shared by preview, snapshot, product scores, scheduled snapshots and F06.
 * v(i) = units of COMPLETED, F03-eligible transactions dated within the N days ending on (and including) the
 * analysis date, in the Store time zone, divided by N.
 */
@Service
public class WeightV2Calculator {
    private final TransactionSource source;
    private final UtilityProductRepository products;
    private final ExpiryRiskCalculator risk;
    private final SeasonRepository seasons;
    public WeightV2Calculator(TransactionSource source,UtilityProductRepository products,ExpiryRiskCalculator risk,SeasonRepository seasons) {
        this.source=source;this.products=products;this.risk=risk;this.seasons=seasons;
    }
    public record SeasonScore(BigDecimal weight,Integer seasonId) { public static final SeasonScore NONE=new SeasonScore(BigDecimal.ZERO,null); }
    public record ProductWeight(int productId,ExpiryRiskCalculator.Result expiry,SeasonScore season,BigDecimal weight,List<String> warnings,
        PrioritySource prioritySource, BigDecimal priorityValue, long sellableStock) {}

    public List<SeasonCopy> activeSeasons(int store,LocalDate analysisDate) { return seasons.active(store,analysisDate); }

    /** Units sold per product in the sales window ending on analysisDate (inclusive). */
    public Map<Integer,Long> unitsSold(int store,LocalDate analysisDate,int windowDays) {
        var from=analysisDate.minusDays(windowDays-1L);
        var units=new HashMap<Integer,Long>();
        for(var tx:source.load(store,from,analysisDate)) {
            if(tx.storeId()!=store||!tx.eligible()||tx.occurredOn()==null||tx.occurredOn().isBefore(from)||tx.occurredOn().isAfter(analysisDate))continue;
            for(var item:tx.items())units.merge(item.productId(),(long)item.quantity(),Long::sum);
        }
        return units;
    }
    /** P2: a product in several active seasons gets the highest weight; ties go to the lowest seasonId. */
    public static Map<Integer,SeasonScore> seasonScores(List<SeasonCopy> active) {
        var scores=new HashMap<Integer,SeasonScore>();
        var ordered=new ArrayList<>(active);ordered.sort(Comparator.comparingInt(SeasonCopy::seasonId));
        for(var season:ordered)for(int product:season.productIds())
            scores.merge(product,new SeasonScore(season.weight(),season.seasonId()),(a,b)->b.weight().compareTo(a.weight())>0?b:a);
        return scores;
    }
    /** Null without sales in the window, or for a product that is not sold; 0 when nothing is left to sell. */
    public static BigDecimal daysToSellOut(boolean active,long sellable,int windowDays,long sold) {
        return !active?null:sellable==0?BigDecimal.ZERO:sold==0?null:
            BigDecimal.valueOf(sellable).multiply(BigDecimal.valueOf(windowDays)).divide(BigDecimal.valueOf(sold),2,java.math.RoundingMode.HALF_UP);
    }
    public ProductWeight product(int store,UtilityProductRepository.Product product,LocalDate analysisDate,WeightV2 config,
            Map<Integer,Long> unitsSold,Map<Integer,SeasonScore> seasonScores) {
        var batches="ACTIVE".equals(product.status())?products.riskBatches(store,product.id()):List.<ExpiryRiskCalculator.Batch>of();
        var expiry=risk.calculate(product.requiresExpiry(),batches,analysisDate,config.salesWindowDays(),unitsSold.getOrDefault(product.id(),0L));
        var season=seasonScores.getOrDefault(product.id(),SeasonScore.NONE);
        long stock = batches.stream().filter(b -> "ACTIVE".equals(b.status()) && b.remainingQuantity() > 0
                && !BatchExpiryRules.isExpired(b.expiryDate(),analysisDate))
            .mapToLong(ExpiryRiskCalculator.Batch::remainingQuantity).sum();
        var source = product.requiresExpiry() ? PrioritySource.EXPIRY : PrioritySource.STOCK;
        var value = expiry.score();
        var numerator = expiry.riskScaled();
        var denominator = expiry.eligibleScaled();
        if (source == PrioritySource.STOCK) {
            value = stock == 0 ? BigDecimal.ZERO : product.stockPriority();
            numerator = value.unscaledValue();
            denominator = java.math.BigInteger.TEN.pow(value.scale());
        }
        var weight=UtilityMath.weightV2(config.lambda(),config.alpha(),config.beta(),numerator,denominator,season.weight());
        var warnings=new ArrayList<String>(expiry.evidence().warnings());
        if(!expiry.batchesMissingPushDay().isEmpty())warnings.add("Product "+product.id()+": batches "+expiry.batchesMissingPushDay()+" have no push day and are excluded from expiry risk");
        if(expiry.evidence().warnings().contains(ExpiryRiskCalculator.SLOW_MOVING))warnings.add("Product "+product.id()+": "+ExpiryRiskCalculator.SLOW_MOVING+" (no units sold in the last "+config.salesWindowDays()+" days; U_expiry = 0)");
        if("NO_SELLABLE_BATCH".equals(expiry.status()))warnings.add("Product "+product.id()+": no sellable batch; historical transactions retained");
        if (source == PrioritySource.STOCK && stock == 0)
            warnings.add("Product " + product.id() + ": " + ("ACTIVE".equals(product.status())
                ? "Out of stock: priority is not applied" : "Product is inactive: priority is not applied"));
        return new ProductWeight(product.id(),expiry,season,weight,List.copyOf(warnings),source,value,stock);
    }
}
