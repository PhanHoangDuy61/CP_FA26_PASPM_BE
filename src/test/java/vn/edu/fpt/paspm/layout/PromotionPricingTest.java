package vn.edu.fpt.paspm.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.layout.PromotionPricing.DiscountType;

class PromotionPricingTest {
    @Test
    void calculatesPercentAndFixedDiscountsWithMoneyRounding() {
        assertPrice("100.01", "12.34", "87.67",
                PromotionPricing.calculate(new BigDecimal("100.01"), DiscountType.PERCENT,
                        new BigDecimal("12.34")));
        assertPrice("100.00", "30.00", "70.00",
                PromotionPricing.calculate(new BigDecimal("100.00"), DiscountType.FIXED_AMOUNT,
                        new BigDecimal("30")));
        assertPrice("100.00", "100.00", "0.00",
                PromotionPricing.calculate(new BigDecimal("100.00"), DiscountType.FIXED_AMOUNT,
                        new BigDecimal("120")));
        assertPrice("100.00", "0.00", "100.00",
                PromotionPricing.calculate(new BigDecimal("100"), DiscountType.FIXED_PRICE,
                        new BigDecimal("100.004")));
    }

    @Test
    void rejectsOutOfRangePercentAndFixedBundlePrice() {
        assertThrows(ApiException.class, () -> PromotionPricing.calculate(
                new BigDecimal("10.00"), DiscountType.PERCENT, new BigDecimal("100.01")));
        assertThrows(ApiException.class, () -> PromotionPricing.calculate(
                new BigDecimal("10.00"), DiscountType.FIXED_PRICE, new BigDecimal("10.01")));
        assertThrows(ApiException.class, () -> PromotionPricing.calculate(
                new BigDecimal("10.00"), DiscountType.FIXED_AMOUNT, new BigDecimal("-0.01")));
    }

    @Test
    void belowCostRequiresStoreAdminConfirmationAndReason() {
        BigDecimal finalPrice = new BigDecimal("8.00");
        BigDecimal cost = new BigDecimal("9.00");
        assertThrows(ApiException.class, () -> PromotionPricing.requireCostFloor("Milk",
                finalPrice, cost, true, false, true, "Clearance"));
        assertThrows(ApiException.class, () -> PromotionPricing.requireCostFloor("Milk",
                finalPrice, cost, false, true, true, "Clearance"));
        assertThrows(ApiException.class, () -> PromotionPricing.requireCostFloor("Milk",
                finalPrice, cost, true, true, true, " "));
        PromotionPricing.requireCostFloor("Milk",finalPrice, cost, true, true, true, "Clearance");
        PromotionPricing.requireCostFloor("Milk",new BigDecimal("9.00"), cost, false, false, false, null);
    }

    private static void assertPrice(String reference, String discount, String finalPrice, PromotionPricing.Price actual) {
        assertEquals(new BigDecimal(reference), actual.referencePrice());
        assertEquals(new BigDecimal(discount), actual.discountAmount());
        assertEquals(new BigDecimal(finalPrice), actual.finalPrice());
    }
}
