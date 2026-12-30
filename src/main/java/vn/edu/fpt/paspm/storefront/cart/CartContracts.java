package vn.edu.fpt.paspm.storefront.cart;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import vn.edu.fpt.paspm.common.StrictIntegerDeserializer;
import vn.edu.fpt.paspm.storefront.StorefrontContracts.PublicStore;

public final class CartContracts {
    private CartContracts() {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record AddCartItem(
            @NotNull @Positive @JsonDeserialize(using = StrictIntegerDeserializer.class) Integer productId,
            @NotNull @Positive @JsonDeserialize(using = StrictIntegerDeserializer.class) Integer quantity) {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record ChangeCartItemQuantity(
            @NotNull @Positive @JsonDeserialize(using = StrictIntegerDeserializer.class) Integer quantity) {}

    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record AddBundle(
            @NotBlank @JsonDeserialize(using = BundleKeyDeserializer.class) String bundleKey) {}

    static final class BundleKeyDeserializer extends JsonDeserializer<String> {
        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.reportInputMismatch(String.class, "bundleKey must be a JSON string");
            }
            return parser.getText();
        }
    }

    public record BundleComponentResult(int productId, int requested, int added) {}

    public record BundleAddResult(CartView cart, List<BundleComponentResult> components) {}

    public record BundleAddRejected(@NotNull String error,
            @NotNull @Schema(allowableValues = {"BUNDLE_ADD_REJECTED"}) String code,
            @NotNull List<BundleComponentResult> components) {}

    public record BundleConflict(@NotNull String error,
            @NotNull @Schema(allowableValues = {"CART_VERSION_CONFLICT", "BUNDLE_UNAVAILABLE"}) String code) {}

    public enum CartLineState { AVAILABLE, OUT_OF_STOCK, NO_LONGER_AVAILABLE }

    public record CartLineView(long itemId, int productId,
            @Schema(types = {"string", "null"}) String name,
            @Schema(types = {"string", "null"}) String imageUrl,
            @Schema(types = {"string", "null"}) String unit,
            int quantity,
            @Schema(types = {"number", "null"}) BigDecimal unitPrice,
            BigDecimal discountAmount,
            @Schema(types = {"number", "null"}) BigDecimal lineTotal,
            CartLineState state, boolean addedFromBundle) {}

    public record CartView(
            @Schema(types = {"integer", "null"}, format = "int64") Long cartId,
            PublicStore store, long version, @Schema(allowableValues = {"VND"}) String currency,
            @Schema(types = {"string", "null"}, format = "date-time") Instant updatedAt,
            List<CartLineView> items, @Schema(types = {"number", "null"}) BigDecimal subtotal,
            BigDecimal savings) {
        @com.fasterxml.jackson.annotation.JsonProperty("originalSubtotal")
        @io.swagger.v3.oas.annotations.media.Schema(types = {"number", "null"}, accessMode = io.swagger.v3.oas.annotations.media.Schema.AccessMode.READ_ONLY)
        public BigDecimal originalSubtotal() {
            return subtotal == null || savings == null ? null : subtotal.add(savings);
        }
    }
}
