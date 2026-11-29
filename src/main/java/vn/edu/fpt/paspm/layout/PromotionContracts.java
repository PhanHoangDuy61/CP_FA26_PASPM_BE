package vn.edu.fpt.paspm.layout;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import vn.edu.fpt.paspm.common.StrictIntegerDeserializer;

public final class PromotionContracts {
    private PromotionContracts() {}

    public enum PromotionType { PRODUCT, BUNDLE }
    public enum PromotionDiscountType { PERCENT, FIXED_AMOUNT, FIXED_PRICE }

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record CreatePromotionRequest(
            @NotNull PromotionType type,
            @JsonDeserialize(using = StrictIntegerDeserializer.class) Integer productId,
            @NotNull @Positive Long layoutId,
            @NotNull @Positive Integer blockNo,
            @NotNull PromotionDiscountType discountType,
            @NotNull BigDecimal discountValue,
            @NotNull Instant startsAt,
            @NotNull Instant endsAt,
            boolean allowBelowCost,
            @Size(max = 1000) String belowCostReason) {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record UpdatePromotionRequest(
            @NotNull @Positive Long expectedVersion,
            @NotNull PromotionType type,
            @JsonDeserialize(using = StrictIntegerDeserializer.class) Integer productId,
            @NotNull @Positive Long layoutId,
            @NotNull @Positive Integer blockNo,
            @NotNull PromotionDiscountType discountType,
            @NotNull BigDecimal discountValue,
            @NotNull Instant startsAt,
            @NotNull Instant endsAt,
            boolean allowBelowCost,
            @Size(max = 1000) String belowCostReason) {}

    public record PromotionView(long promotionId, long campaignId, PromotionType type, Integer productId,
            long layoutId, int blockNo, PromotionDiscountType discountType, BigDecimal discountValue,
            BigDecimal referencePrice, BigDecimal referenceCost, BigDecimal finalPrice,
            Instant startsAt, Instant endsAt, boolean allowBelowCost, String belowCostReason,
            Integer approvedBy, Instant activatedAt, long version) {}

    public record PromotionCheck(boolean valid, List<String> errors) {}
}
