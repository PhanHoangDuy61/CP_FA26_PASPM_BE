package vn.edu.fpt.paspm.storefront;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import vn.edu.fpt.paspm.catalog.store.StoreContracts.Industry;

public final class StorefrontContracts {
    private StorefrontContracts() {}

    /** FR-09.3: a public product is AVAILABLE or OUT_OF_STOCK (no quantity is exposed). */
    public enum Availability { AVAILABLE, OUT_OF_STOCK }

    /**
     * A public Store: its slug, name and branding. {@code iconUrl} and {@code bannerUrl} are the public image URLs
     * ({@code /api/public/stores/{storeId}/images/{fileName}}, DEC-20261123-01), {@code null} without an image.
     * The Store id is not a field; it only appears inside those URLs.
     */
    public record PublicStore(String storeSlug, String name,
            @Schema(description = "The Store industry, used to pick a default picture") Industry industry,
            @Schema(types = {"string", "null"}, description = "Public URL of the current Store icon, null without one") String iconUrl,
            @Schema(types = {"string", "null"}, description = "Public URL of the current Store banner, null without one") String bannerUrl) {}
    /** The Store inside the home view; the same fields as {@link PublicStore}. */
    public record StoreSummary(String storeSlug, String name,
            @Schema(description = "The Store industry, used to pick a default picture") Industry industry,
            @Schema(types = {"string", "null"}, description = "Public URL of the current Store icon, null without one") String iconUrl,
            @Schema(types = {"string", "null"}, description = "Public URL of the current Store banner, null without one") String bannerUrl) {}
    public enum ShelfType { CATEGORY, MORE_IN, MORE_FROM_STORE, CART }
    public record CategoryShelf(Integer categoryId, String name, ShelfType type, List<ProductCard> products) {}
    public record ProductCategory(Integer categoryId, String name) {}
    public record ProductCard(int productId, String name, String description, String imageUrl,
            String unit, BigDecimal sellingPrice, ProductCategory category, Availability availability,
            @JsonInclude(JsonInclude.Include.NON_NULL) PromotionOffer promotion) {}
    public record PromotionOffer(BigDecimal referencePrice, BigDecimal discountAmount, BigDecimal promotionalPrice,
            Instant startsAt, Instant endsAt) {}
    public record StorefrontProductPage(List<ProductCard> items, int page, int pageSize, long totalElements) {}
    public record CatalogCategory(Integer categoryId, String name, List<ProductCard> products) {}
    public record HomePlacement(String type, int blockNo, int startPosition, List<ProductCard> products,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(description = "Opaque F10 key for a BUNDLE with at least two distinct Products in the active selected Layout B revision")
            String bundleKey,
            @JsonInclude(JsonInclude.Include.NON_NULL) PromotionOffer promotion,
            @Schema(types = {"integer", "null"}, description = "CROSS_SELL only: the anchor product shared by every "
                    + "source recommendation of the block; null for manual or mixed-anchor blocks and other types")
            Integer anchorProductId,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(description = "Opaque interaction context for supported recommendation blocks on the selected revision")
            String interactionKey) {}
    public record HomeZone(String name, List<HomePlacement> placements) {}
    public record Highlight(String key, List<ProductCard> products) {}
    public record HomeView(StoreSummary store, String campaignName,
            @Schema(types = {"string", "null"}) String fallbackType,
            List<HomeZone> zones, List<CatalogCategory> catalog, List<Highlight> highlights,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean personalisation) {}
}
