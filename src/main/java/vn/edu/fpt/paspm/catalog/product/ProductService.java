package vn.edu.fpt.paspm.catalog.product;

import java.net.URI;
import java.net.URISyntaxException;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.oauth2.jwt.Jwt;

import vn.edu.fpt.paspm.catalog.CatalogAccess;
import vn.edu.fpt.paspm.catalog.CatalogContracts.ProductPage;
import vn.edu.fpt.paspm.catalog.CatalogContracts.ProductRequest;
import vn.edu.fpt.paspm.catalog.CatalogContracts.ProductView;
import vn.edu.fpt.paspm.catalog.CatalogLimits;
import vn.edu.fpt.paspm.catalog.category.CategoryRepository;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.utility.UtilitySettingsRepository;
import vn.edu.fpt.paspm.utility.UtilityTimeZone;
import vn.edu.fpt.paspm.utility.WeightV2Calculator;

@Service
public class ProductService {
    private static final Set<String> STATUSES = Set.of("ACTIVE", "INACTIVE");
    private static final Map<String, String> SORTS = Map.of(
            "name", "p.name",
            "sku", "p.sku",
            "category", "c.name",
            "unit", "p.unit",
            "costPrice", "p.cost_price",
            "sellingPrice", "p.selling_price",
            "status", "p.status",
            "requiresExpiry", "p.requires_expiry",
            "stockQuantity", "stock_quantity");
    /** Computed for the whole Store, so they are sorted here and not in SQL. */
    private static final Map<String, java.util.function.Function<ProductView, BigDecimal>> PRIORITY_SORTS = Map.of(
            "stockPriority", ProductView::stockPriority, "estimatedDaysToSellOut", ProductView::estimatedDaysToSellOut);
    private final ProductRepository products;
    private final CategoryRepository categories;
    private final CatalogAccess access;
    private final CatalogLimits limits;

    private final UtilityTimeZone timeZone;
    private final ProductImageService images;
    private final WeightV2Calculator weights;
    private final UtilitySettingsRepository settings;

    public ProductService(ProductRepository products, CategoryRepository categories, CatalogAccess access, CatalogLimits limits,
                          UtilityTimeZone timeZone, ProductImageService images,
                          WeightV2Calculator weights, UtilitySettingsRepository settings) {
        this.products = products; this.categories = categories; this.access = access; this.limits = limits;
        this.timeZone = timeZone; this.images = images; this.weights = weights; this.settings = settings;
    }

    @Transactional(readOnly = true)
    public ProductPage list(Jwt jwt, String search, Integer categoryId, String status,
                            int page, int pageSize, String sortBy, String sortDirection, boolean includePriority) {
        int storeId = access.currentStoreId(jwt);
        if (page < 0 || pageSize < 1 || pageSize > 100) throw new ApiException(400, "Invalid pagination");
        if (!status.isBlank()) validateStatus(status);
        var prioritySort = PRIORITY_SORTS.get(sortBy);
        String column = prioritySort == null ? SORTS.get(sortBy) : "p.product_id";
        if (column == null) throw new ApiException(400, "Unsupported sort field");
        String direction = sortDirection.equalsIgnoreCase("asc") ? "ASC"
                : sortDirection.equalsIgnoreCase("desc") ? "DESC" : null;
        if (direction == null) throw new ApiException(400, "Sort direction must be asc or desc");
        if (categoryId != null && categories.find(storeId, categoryId) == null) {
            throw new ApiException(404, "Category not found");
        }
        if (prioritySort == null) {
            var found = products.search(storeId, search, categoryId, status, page, pageSize, column, direction);
            return includePriority ? withContent(found, withPriorities(storeId, found.content())) : found;
        }
        var matching = products.search(storeId, search, categoryId, status, 0, Integer.MAX_VALUE, column, "ASC");
        var order = direction.equals("ASC") ? Comparator.<BigDecimal>naturalOrder() : Comparator.<BigDecimal>reverseOrder();
        var sorted = withPriorities(storeId, matching.content()).stream()
                .sorted(Comparator.comparing(prioritySort, Comparator.nullsLast(order))) // stable: equal values keep the product ID order
                .skip((long) page * pageSize).limit(pageSize).toList();
        return new ProductPage(sorted, page, pageSize, matching.totalElements(),
                (int) ((matching.totalElements() + pageSize - 1) / pageSize));
    }

    private static ProductPage withContent(ProductPage page, java.util.List<ProductView> content) {
        return new ProductPage(content, page.page(), page.pageSize(), page.totalElements(), page.totalPages());
    }

    /** The same present values as GET /api/utility/products/{id}/scores, read once for the whole page. */
    private java.util.List<ProductView> withPriorities(int storeId, java.util.List<ProductView> page) {
        var today = timeZone.today();
        int window = settings.config(storeId, false).salesWindowDays();
        var sold = weights.unitsSold(storeId, today, window);
        var sellable = products.sellableQuantities(storeId, today);
        var priorities = products.stockPriorities(storeId);
        return page.stream().map(p -> p.withPriority(priorities.get(p.id()), WeightV2Calculator.daysToSellOut("ACTIVE".equals(p.status()),
                sellable.getOrDefault(p.id(), 0L), window, sold.getOrDefault(p.id(), 0L)))).toList();
    }

    public ProductView get(Jwt jwt, int id) { return requireProduct(access.currentStoreId(jwt), id); }

    @Transactional
    public ProductView create(Jwt jwt, ProductRequest request) {
        int storeId = access.currentStoreId(jwt);
        products.lockStoreForNameWrite(storeId);
        validateRequest(storeId, 0, request, null);
        requireUniqueName(storeId, 0, request.name());
        requireNameConfirmation(storeId, 0, request.name(), request.confirmSimilarName());
        limits.requireProductSlot(storeId);
        return products.create(storeId, request.name(), request.categoryId(), request.unit(),
                request.requiresExpiry(), request.sellingPrice(), request.costPrice(), request.status(),
                request.imageUrl(), request.description());
    }

    @Transactional
    public ProductView update(Jwt jwt, int id, ProductRequest request) {
        int storeId = access.currentStoreId(jwt);
        products.lockStoreForNameWrite(storeId);
        ProductView current = requireProduct(storeId, id);
        boolean priceChangedAtRead = current.sellingPrice().compareTo(request.sellingPrice()) != 0;
        if (priceChangedAtRead) {
            products.lockStoreAndProductForPriceUpdate(storeId, id);
        }
        var previous = products.lockImage(storeId, id).orElseThrow(ProductService::missing);
        current = requireProduct(storeId, id);
        validateRequest(storeId, id, request, previous.url());
        requireUniqueName(storeId, id, request.name());
        requireNameConfirmation(storeId, id, request.name(), request.confirmSimilarName());
        if (current.sellingPrice().compareTo(request.sellingPrice()) != 0
                && products.hasEffectivePromotion(storeId, id, java.time.Instant.now())) {
            throw new ApiException(409,
                    "End or revise the active promotion before changing the standard selling price",
                    "ACTIVE_PROMOTION_PRICE_LOCKED");
        }
        if (request.requiresExpiry() && products.hasExpirylessBatches(id)) {
            throw new ApiException(400, "Cannot require expiry while a batch has no expiry date");
        }
        if (!products.update(storeId, id, request.name(), request.categoryId(), request.unit(),
                request.requiresExpiry(), request.sellingPrice(), request.costPrice(), request.status(),
                request.imageUrl(), request.description())) {
            throw missing();
        }
        if (request.imageUrl() == null || !request.imageUrl().trim().equals(previous.url())) {
            images.removeAfterCommit(id, previous.url());
        }
        return requireProduct(storeId, id);
    }

    /**
     * DEC-20261124-03. Order: 404 (unknown, other Store, already deleted) then 409 (sellable stock first, campaigns always
     * reported) then soft delete. Role is checked before this by the controller (401 -> 403 -> 404).
     */
    @Transactional
    public void delete(Jwt jwt, int id) {
        int storeId = access.currentStoreId(jwt);
        products.lockStoreForNameWrite(storeId);
        var previous = products.lockForDelete(storeId, id).orElseThrow(ProductService::missing);
        long sellable = products.sellableQuantity(id, timeZone.today());
        var campaigns = products.liveCampaigns(storeId, id);
        if (sellable > 0) {
            throw new ProductDeleteBlockedException(ProductDeleteBlockedException.HAS_SELLABLE_STOCK,
                    "The product still has " + sellable + " sellable unit(s) (ACTIVE, not expired); sell, write off or block them first"
                            + (campaigns.isEmpty() ? "" : ", and remove it from the live campaign(s)"),
                    sellable, campaigns);
        }
        if (!campaigns.isEmpty()) {
            throw new ProductDeleteBlockedException(ProductDeleteBlockedException.IN_LIVE_CAMPAIGN,
                    "The product is placed in " + campaigns.size() + " PUBLISHED or ACTIVE campaign layout(s); end the campaign first",
                    0, campaigns);
        }
        if (!products.softDelete(storeId, id, Integer.parseInt(jwt.getSubject()))) throw missing();
        images.removeAfterCommit(id, previous.url());
    }

    @Transactional
    public ProductView updateStatus(Jwt jwt, int id, String status) {
        int storeId = access.currentStoreId(jwt);
        validateStatus(status);
        requireProduct(storeId, id); // a deleted product is 404 and can never be re-activated
        if (!products.updateStatus(storeId, id, status)) throw missing();
        return requireProduct(storeId, id);
    }

    private void validateRequest(int storeId, int productId, ProductRequest request, String currentImageUrl) {
        validateStatus(request.status());
        String imageUrl = request.imageUrl();
        if (imageUrl == null || !imageUrl.trim().equals(currentImageUrl)
                || !ProductImageService.isUploadedUrl(productId, currentImageUrl)) {
            validateImageUrl(imageUrl);
        }
        if (request.categoryId() != null && categories.find(storeId, request.categoryId()) == null) {
            throw new ApiException(404, "Category not found");
        }
    }

    private void requireNameConfirmation(int storeId, int excludedProductId, String name, Boolean confirmed) {
        if (!Boolean.TRUE.equals(confirmed)
                && products.findOtherNames(storeId, excludedProductId).stream()
                        .anyMatch(existing -> similarName(name, existing))) {
            throw new ProductNameConfirmationRequiredException();
        }
    }

    private void requireUniqueName(int storeId, int excludedProductId, String name) {
        String wanted = ProductNameNormalizer.normalize(name);
        if (products.findOtherNames(storeId, excludedProductId).stream()
                .anyMatch(existing -> ProductNameNormalizer.normalize(existing).equals(wanted))) {
            throw new ProductNameAlreadyExistsException();
        }
    }

    private static boolean similarName(String first, String second) {
        String left = normalizeName(first);
        String right = normalizeName(second);
        if (left.equals(right)) return true;
        if (Math.min(left.length(), right.length()) < 4 || Math.abs(left.length() - right.length()) > 1) return false;

        int i = 0;
        int j = 0;
        int edits = 0;
        while (i < left.length() && j < right.length()) {
            if (left.charAt(i) == right.charAt(j)) {
                i++;
                j++;
                continue;
            }
            if (++edits > 1) return false;
            if (left.length() == right.length()) {
                i++;
                j++;
            } else if (left.length() < right.length()) {
                j++;
            } else {
                i++;
            }
        }
        return edits + (i < left.length() || j < right.length() ? 1 : 0) <= 1;
    }

    private static String normalizeName(String name) {
        return ProductNameNormalizer.normalize(name);
    }

    /** F09 display metadata: New URL values must be absolute HTTP(S); an existing uploaded URL may be echoed unchanged on PUT. */
    private void validateImageUrl(String value) {
        if (value == null || value.isBlank()) return;
        try {
            URI uri = new URI(value.trim());
            if (!uri.isAbsolute() || uri.getHost() == null
                    || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
                throw new ApiException(400, "imageUrl must be an absolute HTTP or HTTPS URL");
            }
        } catch (URISyntaxException exception) {
            throw new ApiException(400, "imageUrl must be a valid HTTP or HTTPS URL");
        }
    }

    private ProductView requireProduct(int storeId, int id) {
        ProductView product = products.find(storeId, id);
        if (product == null) throw missing();
        return product;
    }

    private void validateStatus(String status) {
        if (status == null || !STATUSES.contains(status)) throw new ApiException(400, "Invalid product status");
    }

    static ApiException missing() { return new ApiException(404, "Product not found"); }
}
