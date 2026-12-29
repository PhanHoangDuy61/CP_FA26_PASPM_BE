package vn.edu.fpt.paspm.storefront;

import java.time.LocalDate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.layout.LayoutRules;
import vn.edu.fpt.paspm.recommendation.RecommendationContracts.RecPolicy;
import vn.edu.fpt.paspm.utility.UtilitySettingsRepository;
import vn.edu.fpt.paspm.utility.UtilityTimeZone;
import vn.edu.fpt.paspm.storefront.StorefrontRepository.ActiveLayout;
import vn.edu.fpt.paspm.storefront.StorefrontRepository.AvailabilityRow;
import vn.edu.fpt.paspm.storefront.StorefrontRepository.PlacementRow;
import vn.edu.fpt.paspm.storefront.StorefrontRepository.ProductRow;
import vn.edu.fpt.paspm.storefront.StorefrontRepository.RecommendationRow;
import vn.edu.fpt.paspm.storefront.StorefrontRepository.StoreRow;
import static vn.edu.fpt.paspm.storefront.StorefrontContracts.*;

@Service
public class StorefrontService {
    private static final int MAX_PAGE_SIZE = 100;
    private static final Map<String, String> SORTS = Map.of(
            "name", "p.name", "sellingPrice", "p.selling_price");

    private final StorefrontRepository repository;
    private final UtilityTimeZone timeZone;
    private final UtilitySettingsRepository json;
    private final LayoutRules layoutRules;
    private final BundleKeys bundleKeys;
    private final InteractionKeys interactionKeys;

    StorefrontService(StorefrontRepository repository, UtilityTimeZone timeZone,
            UtilitySettingsRepository json, LayoutRules layoutRules, BundleKeys bundleKeys, InteractionKeys interactionKeys) {
        this.repository = repository;
        this.timeZone = timeZone;
        this.json = json;
        this.layoutRules = layoutRules;
        this.bundleKeys = bundleKeys;
        this.interactionKeys = interactionKeys;
    }

    @Transactional(readOnly = true)
    public List<PublicStore> stores() {
        return repository.publicStores().stream()
                .map(StoreRow::toPublic).toList();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public HomeView home(String storeSlug) {
        StoreRow store = requirePublicStore(storeSlug);
        ActiveLayout active = repository.activeLayout(store.id());
        if (active == null) return fallbackHome(store);
        if (!"READY".equals(active.status())) {
            throw new ApiException(503, "The active storefront layout is unavailable");
        }
        layoutRules.requireConfiguredPublicCapacities();
        return activeHome(store, active, repository.hasLayoutRevision(store.id(), active.layoutId(), active.layoutVersion()));
    }

    @Transactional(readOnly = true)
    public StorefrontProductPage products(String storeSlug, String search, Integer categoryId, int page,
            int pageSize, String sortBy, String sortDirection) {
        StoreRow store = requirePublicStore(storeSlug);
        if (page < 0 || pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw new ApiException(400, "Invalid pagination");
        }
        String sortColumn = SORTS.get(sortBy);
        if (sortColumn == null) throw new ApiException(400, "Unsupported sort field");
        String direction = "asc".equalsIgnoreCase(sortDirection) ? "ASC"
                : "desc".equalsIgnoreCase(sortDirection) ? "DESC" : null;
        if (direction == null) throw new ApiException(400, "Sort direction must be asc or desc");
        if (categoryId != null && !repository.categoryExists(store.id(), categoryId)) {
            throw new ApiException(404, "Category not found");
        }
        var result = repository.products(store.id(), search, categoryId, sortColumn, direction, page, pageSize);
        var productIds = ids(result.items());
        var availability = repository.availability(store.id(), productIds, timeZone.today());
        var promotions = repository.activeProductPromotions(store.id(), productIds, Instant.now());
        return new StorefrontProductPage(cards(result.items(), availability, promotions),
                page, pageSize, result.totalElements());
    }

    @Transactional(readOnly = true)
    public ProductCard product(String storeSlug, int productId) {
        StoreRow store = requirePublicStore(storeSlug);
        ProductRow product = repository.activeProduct(store.id(), productId);
        if (product == null) throw new ApiException(404, "Product not found");
        List<Integer> ids = List.of(product.id());
        Map<Integer, AvailabilityRow> availability = repository.availability(store.id(), ids, timeZone.today());
        var promotions = repository.activeProductPromotions(store.id(), ids, Instant.now());
        return card(product, availability.get(product.id()), promotions.get(product.id()));
    }

    private StoreRow requirePublicStore(String slug) {
        StoreRow store = repository.publicStore(slug);
        if (store == null) throw new ApiException(404, "Storefront not found");
        return store;
    }

    private HomeView fallbackHome(StoreRow store) {
        List<ProductRow> products = repository.activeProductsByCategory(store.id());
        List<Integer> productIds = ids(products);
        Map<Integer, AvailabilityRow> availability = repository.availability(store.id(), productIds, timeZone.today());
        var promotions = repository.activeProductPromotions(store.id(), productIds, Instant.now());
        Map<CategoryKey, List<ProductCard>> grouped = new LinkedHashMap<>();
        for (ProductRow product : products) {
            grouped.computeIfAbsent(new CategoryKey(product.categoryId(),
                    product.categoryName() == null ? "Uncategorized" : product.categoryName()),
                    ignored -> new ArrayList<>())                    .add(card(product, availability.get(product.id()), promotions.get(product.id())));
        }
        List<CatalogCategory> catalog = grouped.entrySet().stream()
                .map(entry -> new CatalogCategory(entry.getKey().id(), entry.getKey().name(),
                        List.copyOf(entry.getValue())))
                .toList();
        LocalDate today = timeZone.today();
        List<Highlight> highlights = new ArrayList<>();
        for (String key : List.of("PUSH_PRIORITY", "SEASONAL", "NEW_ARRIVALS")) {
            List<ProductRow> selected = repository.highlightProducts(store.id(), today, key);
            if (!selected.isEmpty()) {
                List<Integer> selectedIds = ids(selected);
                Map<Integer, AvailabilityRow> selectedAvailability =
                        repository.availability(store.id(), selectedIds, today);
                var selectedPromotions = repository.activeProductPromotions(store.id(), selectedIds, Instant.now());
                highlights.add(new Highlight(key, cards(selected, selectedAvailability, selectedPromotions)));
            }
        }
        return new HomeView(store.toSummary(), null, "DEFAULT_CATALOG",
                List.of(), catalog, List.copyOf(highlights), null);
    }

    HomeView activeHome(StoreRow store, ActiveLayout active, boolean issueInteractionKeys) {
        List<PlacementRow> rows = repository.placements(store.id(), active.layoutId());
        Instant now = Instant.now();
        List<Integer> productIds = rows.stream().map(PlacementRow::productId).distinct().toList();
        Map<Integer, AvailabilityRow> availability = repository.availability(store.id(),
                productIds, timeZone.today());
        var promotions = repository.activeProductPromotions(store.id(), productIds, now);
        List<Long> recommendationIds = rows.stream().map(PlacementRow::recommendationId)
                .filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, RecommendationRow> recommendations = repository.recommendations(store.id(), recommendationIds);
        Map<Long, List<Integer>> recommendationProducts =
                repository.recommendationProducts(store.id(), recommendationIds);

        var zones = new LinkedHashMap<String, List<HomePlacement>>();
        var layoutBlocks = new LinkedHashMap<LayoutBlockKey, List<PlacementRow>>();
        for (PlacementRow row : rows) {
            layoutBlocks.computeIfAbsent(new LayoutBlockKey(row.zone(), row.blockNo()),
                    ignored -> new ArrayList<>()).add(row);
        }

        Map<Integer, List<Integer>> revisionBundles = "B".equals(active.role())
                ? repository.revisionBundles(store.id(), active.layoutId(), active.layoutVersion()) : Map.of();
        for (Map.Entry<LayoutBlockKey, List<PlacementRow>> entry : layoutBlocks.entrySet()) {
            List<PlacementRow> block = entry.getValue();
            PlacementRow first = block.get(0);
            boolean purchasable = "B".equals(active.role()) && "BUNDLE".equals(first.zone());
            List<Integer> members = revisionBundles.getOrDefault(first.blockNo(), List.of());
            if (purchasable && !LayoutRules.hasDistinctBundleProducts(members)) continue;
            List<ProductCard> products = new ArrayList<>();
            for (PlacementRow row : block) {
                if (purchasable) {
                    AvailabilityRow value = availability.get(row.productId());
                    if (members.contains(row.productId()) && publicProduct(row, value)) {
                        products.add(card(row, value, promotions.get(row.productId())));
                    }
                    continue;
                }
                RecommendationRow recommendation = row.recommendationId() == null
                        ? null : recommendations.get(row.recommendationId());
                List<Integer> storedProducts = row.recommendationId() == null
                        ? null : recommendationProducts.get(row.recommendationId());
                if (validPlacement(active, row, recommendation, storedProducts, availability)) {
                    products.add(card(row, availability.get(row.productId()), promotions.get(row.productId())));
                }
            }
            if (purchasable || !products.isEmpty()) {
                String key = purchasable ? bundleKeys.encode(new BundleKeys.BlockRef(store.id(),
                        active.campaignId(), active.layoutId(), active.layoutVersion(), first.blockNo())) : null;
                zones.computeIfAbsent(first.zone(), ignored -> new ArrayList<>()).add(new HomePlacement(
                        first.zone(), first.blockNo(), first.position(), List.copyOf(products), key,
                        purchasable ? repository.activeBundlePromotion(store.id(), active.campaignId(),
                                active.layoutId(), first.blockNo(), now) : null,
                        crossSellAnchor(first.zone(), block, recommendations),
                        issueInteractionKeys && !products.isEmpty() ? interactionKey(store, active, first) : null));
            }
        }
        List<HomeZone> result = zones.entrySet().stream()
                .map(entry -> new HomeZone(entry.getKey(), List.copyOf(entry.getValue())))
                .toList();
        return new HomeView(store.toSummary(), active.campaignName(),
                null, result, List.of(), List.of(), active.personalisation() ? Boolean.TRUE : null);
    }

    private String interactionKey(StoreRow store, ActiveLayout active, PlacementRow placement) {
        return switch (placement.zone()) {
            case "BANNER", "BUNDLE", "CROSS_SELL", "FBT" -> interactionKeys.issue(new InteractionKeys.Context(
                    store.id(), active.campaignId(), active.layoutId(), active.layoutVersion(),
                    InteractionKeys.BlockType.valueOf(placement.zone()), placement.blockNo()));
            default -> null;
        };
    }

    /**
     * The anchor product of a CROSS_SELL block: the anchor every stored placement's source recommendation shares.
     * A manual placement, a missing source or two different anchors give null, and so does every other type.
     */
    static Integer crossSellAnchor(String zone, List<PlacementRow> block, Map<Long, RecommendationRow> recommendations) {
        if (!"CROSS_SELL".equals(zone)) return null;
        List<Integer> sourceAnchors = new ArrayList<>();
        for (PlacementRow row : block) {
            RecommendationRow source = row.recommendationId() == null ? null : recommendations.get(row.recommendationId());
            sourceAnchors.add(source != null && "CROSS_SELL".equals(source.type()) ? source.anchorProductId() : null);
        }
        return LayoutRules.sharedCrossSellAnchor(sourceAnchors);
    }

    private boolean validPlacement(ActiveLayout active, PlacementRow row, RecommendationRow recommendation,
            List<Integer> storedProducts,
            Map<Integer, AvailabilityRow> availability) {
        AvailabilityRow value = availability.get(row.productId());
        if (!publicProduct(row, value) || value.missingRequiredExpiry() || value.sellableQuantity() < 1) return false;
        if (row.recommendationId() == null) return true;
        if (recommendation == null || !"APPROVED".equals(recommendation.status())
                || recommendation.snapshotId() != active.snapshotId()
                || row.recommendationSnapshotId() == null
                || row.recommendationSnapshotId() != active.snapshotId()
                || storedProducts == null || !storedProducts.contains(row.productId())) return false;
        RecPolicy policy = policy(recommendation);
        return policy.minimumSellableQuantity() >= 1
                && value.sellableQuantity() >= policy.minimumSellableQuantity();
    }

    private record LayoutBlockKey(String zone, int blockNo) {}

    private RecPolicy policy(RecommendationRow recommendation) {
        return json.read(recommendation.policy(), RecPolicy.class);
    }

    private List<ProductCard> cards(List<ProductRow> products, Map<Integer, AvailabilityRow> availability,
            Map<Integer, PromotionOffer> promotions) {
        return products.stream().map(product -> card(product, availability.get(product.id()),
                promotions.get(product.id()))).toList();
    }

    ProductCard card(ProductRow product, AvailabilityRow availability, PromotionOffer promotion) {
        return new ProductCard(product.id(), product.name(), product.description(), product.imageUrl(),
                product.unit(), product.sellingPrice(), category(product.categoryId(), product.categoryName()),
                availability != null && availability.productActive() && availability.sellableQuantity() > 0
                        ? Availability.AVAILABLE : Availability.OUT_OF_STOCK, promotion);
    }

    private ProductCard card(PlacementRow product, AvailabilityRow availability, PromotionOffer promotion) {
        return new ProductCard(product.productId(), product.name(), product.description(), product.imageUrl(),
                product.unit(), product.sellingPrice(), category(product.categoryId(), product.categoryName()),
                availability != null && availability.productActive() && availability.sellableQuantity() > 0
                        ? Availability.AVAILABLE : Availability.OUT_OF_STOCK, promotion);
    }

    private ProductCategory category(Integer id, String name) {
        return id == null ? null : new ProductCategory(id, name);
    }

    private boolean publicProduct(PlacementRow row, AvailabilityRow availability) {
        return "ACTIVE".equals(row.productStatus()) && availability != null && availability.productActive();
    }

    private List<Integer> ids(List<ProductRow> products) {
        return products.stream().map(ProductRow::id).distinct().toList();
    }

    private record CategoryKey(Integer id, String name) {}
}
