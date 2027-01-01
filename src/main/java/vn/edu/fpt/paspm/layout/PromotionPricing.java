package vn.edu.fpt.paspm.layout;

import java.math.BigDecimal;
import java.math.RoundingMode;
import vn.edu.fpt.paspm.common.ApiException;

/** Deterministic VND pricing for campaign offers; F02 sellingPrice is never mutated. */
final class PromotionPricing {
    enum DiscountType { PERCENT, FIXED_AMOUNT, FIXED_PRICE }
    record Price(BigDecimal referencePrice, BigDecimal discountAmount, BigDecimal finalPrice) {}
    private static final BigDecimal MAX_PERCENT = BigDecimal.valueOf(100);

    private PromotionPricing() {}

    static Price calculate(BigDecimal referencePrice, DiscountType type, BigDecimal value) {
        if (referencePrice == null || type == null || value == null
                || referencePrice.signum() < 0 || value.signum() < 0) {
            throw new ApiException(400, "Promotion prices must be non-negative");
        }
        BigDecimal normalizedReference = money(referencePrice);
        BigDecimal normalizedValue = money(value);
        BigDecimal finalPrice = switch (type) {
            case PERCENT -> {
                if (normalizedValue.compareTo(MAX_PERCENT) > 0) {
                    throw new ApiException(400, "Percent discount must be between 0 and 100");
                }
                yield normalizedReference.multiply(BigDecimal.ONE.subtract(normalizedValue.movePointLeft(2)))
                        .setScale(2, RoundingMode.HALF_UP);
            }
            case FIXED_AMOUNT -> normalizedReference.subtract(normalizedValue).max(BigDecimal.ZERO);
            case FIXED_PRICE -> {
                if (normalizedValue.compareTo(normalizedReference) > 0) {
                    throw new ApiException(400, "Fixed promotional price cannot exceed reference price");
                }
                yield normalizedValue;
            }
        };
        return new Price(normalizedReference, normalizedReference.subtract(finalPrice).setScale(2, RoundingMode.HALF_UP),
                finalPrice.setScale(2, RoundingMode.HALF_UP));
    }

    static void requireCostFloor(String target, BigDecimal finalPrice, BigDecimal totalCost,
            boolean storeAdmin, boolean confirmed, boolean allowBelowCost, String reason) {
        if (totalCost != null && finalPrice.compareTo(money(totalCost)) < 0
                && (!storeAdmin || !confirmed || !allowBelowCost || reason == null || reason.isBlank())) {
            throw new ApiException(409,
                    "Promotion price for " + target + " is below cost; Store Admin confirmation and a reason are required",
                    "PROMOTION_BELOW_COST");
        }
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
