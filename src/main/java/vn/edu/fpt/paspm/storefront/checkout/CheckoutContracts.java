package vn.edu.fpt.paspm.storefront.checkout;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import vn.edu.fpt.paspm.common.StrictLongDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

public final class CheckoutContracts {
    private CheckoutContracts() {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record CreateOrderRequest(@NotNull @Positive
            @JsonDeserialize(using = StrictLongDeserializer.class) Long quoteId, String paymentMethod,
            @Schema(implementation = PickupContact.class, requiredMode = Schema.RequiredMode.REQUIRED)
            com.fasterxml.jackson.databind.JsonNode contact) {
        @Override public String toString() { return "CreateOrderRequest[redacted]"; }
    }

    public record ContactError(String error, java.util.Map<String, String> fieldErrors) {}

    public record PickupLocation(String name, String address, String phone) {}
    public record StatusEvent(String status, Instant time, String actor, String reason, String note) {}
    public record OrderDetail(@com.fasterxml.jackson.annotation.JsonUnwrapped OrderView order,
            @Schema(description = "Pickup contact for the owning customer and the Store Admin of the same Store (DEC-20261230-02). "
                    + "Always null for a Merchandiser, and null for orders created before contact was required.", nullable = true) PickupContact contact, PickupLocation pickup, List<StatusEvent> history) {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record OrderStatusRequest(@NotNull @PositiveOrZero
            @JsonDeserialize(using = StrictLongDeserializer.class) Long expectedVersion,
            @NotBlank String status,
            @Schema(allowableValues={"OUT_OF_STOCK","CUSTOMER_REQUEST","NOT_COLLECTED","OTHER"}) String reason,
            @jakarta.validation.constraints.Size(max=200) String note) {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record PaymentAccountRequest(@NotBlank String bankCode,
            @NotBlank String accountNumber, @NotBlank String accountName) {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record RefundRequest(@NotNull @DecimalMin(value = "0.01") BigDecimal amount,
            @NotBlank String reason, @NotBlank String reference) {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record ReconciliationRequest(@NotBlank String resolution,
            @NotBlank String reason, String reference) {}

    public record QuoteItem(int productId, String name, int quantity, BigDecimal unitPrice,
            BigDecimal discountAmount, BigDecimal lineTotal, String imageUrl) {}
    public record QuoteView(long quoteId, long cartVersion, String currency, Instant quotedAt,
            Instant expiresAt, List<QuoteItem> items, BigDecimal subtotal,
            BigDecimal savings, BigDecimal totalAmount, PickupLocation pickup) {
        @com.fasterxml.jackson.annotation.JsonProperty("originalSubtotal")
        @io.swagger.v3.oas.annotations.media.Schema(types = {"number", "null"}, accessMode = io.swagger.v3.oas.annotations.media.Schema.AccessMode.READ_ONLY)
        public BigDecimal originalSubtotal() {
            return subtotal == null || savings == null ? null : subtotal.add(savings);
        }
    }
    public record OrderItem(int productId, String name, int quantity, BigDecimal unitPrice,
            BigDecimal discountAmount, BigDecimal lineTotal, String imageUrl) {}
    public record OrderSummary(long orderId, String fulfillmentStatus, String paymentStatus,
            BigDecimal totalAmount, Instant createdAt, Instant expiresAt, long version, String paymentMethod,
            String firstProductName, String firstImageUrl, int itemCount, int productCount) {}
    public record OrderView(long orderId, String fulfillmentStatus, String paymentStatus,
            String currency, BigDecimal subtotal, BigDecimal savings, BigDecimal totalAmount,
            BigDecimal paidAmount, Instant createdAt, Instant expiresAt, long version,
            List<OrderItem> items, String paymentMethod) {
        @com.fasterxml.jackson.annotation.JsonProperty("originalSubtotal")
        @io.swagger.v3.oas.annotations.media.Schema(types = {"number", "null"}, accessMode = io.swagger.v3.oas.annotations.media.Schema.AccessMode.READ_ONLY)
        public BigDecimal originalSubtotal() {
            return subtotal == null || savings == null ? null : subtotal.add(savings);
        }
    }
    public record PaymentAccountView(boolean configured, String bankCode, String accountNumber,
            String accountName, long version) {}
    public record PaymentView(long orderId, String paymentStatus, String attemptStatus,
            String bankCode, String accountNumber, String accountName, BigDecimal amount,
            String transferReference, String transferDescription, Instant createdAt, Instant expiresAt,
            String paymentMethod, String qrUrl, String fulfillmentStatus) {}
    public record RefundView(long refundId, long orderId, BigDecimal amount, String reason,
            String reference, Instant createdAt) {}
    public record ReconciliationView(long eventId, String status, String direction,
            BigDecimal amount, Instant receivedAt, String transferReference) {}
}
