package vn.edu.fpt.paspm.recommendation;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.EligibilityStatus;
import vn.edu.fpt.paspm.utility.UtilityVersionedContracts;
import vn.edu.fpt.paspm.utility.UtilityContracts.PrioritySource;

public final class RecommendationVersionedContracts {
    private RecommendationVersionedContracts() {}
    public interface EligibilityEvidence {
        EligibilityStatus status(); List<String> warnings(); String fingerprint();
    }
    /**
     * {@code prioritySource} and {@code priorityValue} exist since W2_EXPIRY_STOCK_SEASON_V1. Older stored evidence, and
     * a Product that is no longer available, have neither; they are then left out of the JSON.
     */
    public record ProductEligibilityV2(int productId,String productStatus,long sellableQuantity,
        EligibilityStatus status,BigDecimal expiryPriorityScore,String expiryStatus,List<String> warnings,
        @JsonInclude(JsonInclude.Include.NON_NULL) PrioritySource prioritySource,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Schema(description="Current U in [0,1]: expiry risk for EXPIRY, saved stock priority for STOCK (0 when INACTIVE or without sellable stock)") BigDecimal priorityValue) {}
    public record EligibilityV2(String scoringVersion,EligibilityStatus status,List<ProductEligibilityV2> products,
        Instant checkedAt,LocalDate asOfDate,String timeZone,List<String> warnings,String fingerprint)
        implements EligibilityEvidence {
        public EligibilityV2 { if(!UtilityVersionedContracts.V2.equals(scoringVersion)&&!UtilityVersionedContracts.STOCK_VERSION.equals(scoringVersion))throw new IllegalArgumentException("Unsupported scoringVersion"); }
    }
}
