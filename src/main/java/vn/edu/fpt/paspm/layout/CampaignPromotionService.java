package vn.edu.fpt.paspm.layout;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.fpt.paspm.catalog.CatalogAccess;
import vn.edu.fpt.paspm.common.ApiException;
import static vn.edu.fpt.paspm.layout.PromotionContracts.*;
import static vn.edu.fpt.paspm.layout.PromotionRepository.*;

@Service
public class CampaignPromotionService {
    private final CatalogAccess access;
    private final PromotionRepository repository;

    CampaignPromotionService(CatalogAccess access, PromotionRepository repository) {
        this.access = access;
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public List<PromotionView> list(Jwt jwt, long campaignId) {
        int store = access.currentStoreId(jwt);
        repository.campaign(store, campaignId, false);
        return repository.promotions(store, campaignId).stream().map(CampaignPromotionService::view).toList();
    }

    @Transactional(readOnly = true)
    public PromotionView get(Jwt jwt, long campaignId, long promotionId) {
        int store = access.currentStoreId(jwt);
        repository.campaign(store, campaignId, false);
        return view(repository.promotion(store, campaignId, promotionId, false));
    }

    @Transactional
    public PromotionView create(Jwt jwt, long campaignId, CreatePromotionRequest request) {
        int store = access.currentStoreId(jwt);
        int actor = actorId(jwt);
        repository.lockStore(store);
        requireDraft(repository.campaign(store, campaignId, true));
        validateRequest(request.type(), request.productId(), request.layoutId(), request.blockNo(),
                request.discountType(), request.discountValue(), request.startsAt(), request.endsAt(),
                request.allowBelowCost(), request.belowCostReason());
        requireTarget(store, campaignId, request.type(), request.productId(), request.layoutId(), request.blockNo());
        long id = repository.insert(store, campaignId, request, actor);
        return view(repository.promotion(store, campaignId, id, false));
    }

    @Transactional
    public PromotionView update(Jwt jwt, long campaignId, long promotionId, UpdatePromotionRequest request) {
        int store = access.currentStoreId(jwt);
        int actor = actorId(jwt);
        repository.lockStore(store);
        requireDraft(repository.campaign(store, campaignId, true));
        PromotionRow current = repository.promotion(store, campaignId, promotionId, true);
        if (current.version() != request.expectedVersion()) {
            throw new ApiException(409, "Campaign promotion version is stale");
        }
        validateRequest(request.type(), request.productId(), request.layoutId(), request.blockNo(),
                request.discountType(), request.discountValue(), request.startsAt(), request.endsAt(),
                request.allowBelowCost(), request.belowCostReason());
        requireTarget(store, campaignId, request.type(), request.productId(), request.layoutId(), request.blockNo());
        repository.update(store, campaignId, promotionId, request, actor);
        return view(repository.promotion(store, campaignId, promotionId, false));
    }

    @Transactional
    public void delete(Jwt jwt, long campaignId, long promotionId) {
        int store = access.currentStoreId(jwt);
        repository.lockStore(store);
        requireDraft(repository.campaign(store, campaignId, true));
        repository.promotion(store, campaignId, promotionId, true);
        repository.delete(store, campaignId, promotionId);
    }

    @Transactional(readOnly = true)
    public PromotionCheck check(Jwt jwt, long campaignId) {
        int store = access.currentStoreId(jwt);
        CampaignState campaign = repository.campaign(store, campaignId, false);
        return check(store, campaignId, campaign.selectedLayoutId());
    }

    void requirePublishable(int storeId, long campaignId, long selectedLayoutId) {
        PromotionCheck result = check(storeId, campaignId, selectedLayoutId);
        if (!result.valid()) throw invalid(result.errors());
    }

    void activate(int storeId, long campaignId, long selectedLayoutId, int actorId, boolean confirmBelowCost) {
        requirePublishable(storeId, campaignId, selectedLayoutId);
        List<PromotionRow> promotions = repository.promotions(storeId, campaignId);
        Instant activatedAt = Instant.now();
        for (PromotionRow promotion : promotions) {
            if (promotion.referencePrice() != null) continue;
            List<ProductPrice> products = targetProducts(storeId, promotion);
            PromotionPricing.Price price = price(promotion, products);
            boolean belowCost = price.finalPrice().compareTo(totalCost(products)) < 0;
            PromotionPricing.requireCostFloor(price.finalPrice(), totalCost(products),
                    true, confirmBelowCost, promotion.allowBelowCost(), promotion.belowCostReason());
            repository.freeze(storeId, promotion, price.referencePrice(), totalCost(products),
                    price.finalPrice(), activatedAt, belowCost ? actorId : null);
        }
    }

    private PromotionCheck check(int storeId, long campaignId, Long selectedLayoutId) {
        List<PromotionRow> promotions = repository.promotions(storeId, campaignId);
        if (promotions.isEmpty()) return new PromotionCheck(true, List.of());
        Set<String> errors = new LinkedHashSet<>();
        if (selectedLayoutId == null || promotions.stream().anyMatch(p -> p.layoutId() != selectedLayoutId)
                || !repository.isBundleLayout(storeId, campaignId, selectedLayoutId)) {
            errors.add("All promotions must target the selected Layout B revision");
        }
        List<List<Integer>> targets = new ArrayList<>();
        for (PromotionRow promotion : promotions) {
            List<ProductPrice> products = targetProducts(storeId, promotion);
            targets.add(products.stream().map(ProductPrice::productId).toList());
            if (promotion.startsAt() == null || promotion.endsAt() == null
                    || !promotion.startsAt().isBefore(promotion.endsAt())) {
                errors.add("Promotion " + promotion.id() + " has an invalid effective period");
            }
            int expected = promotion.type() == PromotionType.PRODUCT ? 1 : 2;
            if (products.size() < expected || (promotion.type() == PromotionType.PRODUCT
                    && (promotion.productId() == null || products.get(0).productId() != promotion.productId()))) {
                errors.add("Promotion " + promotion.id() + " no longer matches its layout placement");
                continue;
            }
            if (products.stream().anyMatch(p -> !"ACTIVE".equals(p.status()) || p.deleted())) {
                errors.add("Promotion " + promotion.id() + " contains an inactive or deleted product");
                continue;
            }
            try {
                PromotionPricing.Price price = price(promotion, products);
                BigDecimal cost = totalCost(products);
                if (price.finalPrice().compareTo(cost) < 0
                        && (!promotion.allowBelowCost() || blank(promotion.belowCostReason()))) {
                    errors.add("Promotion " + promotion.id()
                            + " is below cost and requires Store Admin approval and a reason");
                }
            } catch (ApiException exception) {
                errors.add("Promotion " + promotion.id() + ": " + exception.getMessage());
            }
        }
        checkOverlaps(storeId, promotions, targets, errors);
        return new PromotionCheck(errors.isEmpty(), List.copyOf(errors));
    }

    private void checkOverlaps(int storeId, List<PromotionRow> current, List<List<Integer>> currentTargets,
            Set<String> errors) {
        List<PromotionRow> external = repository.publishablePromotions(storeId,
                current.isEmpty() ? -1 : current.get(0).campaignId());
        var offers = new ArrayList<Offer>();
        for (int i = 0; i < current.size(); i++) offers.add(new Offer(current.get(i), currentTargets.get(i)));
        for (PromotionRow promotion : external) {
            offers.add(new Offer(promotion,
                    repository.componentProductIds(storeId, promotion)));
        }
        for (int i = 0; i < offers.size(); i++) {
            Offer first = offers.get(i);
            if (first.promotion().startsAt() == null || first.promotion().endsAt() == null) continue;
            for (int j = i + 1; j < offers.size(); j++) {
                Offer second = offers.get(j);
                if (first.promotion().campaignId() == second.promotion().campaignId()
                        && first.promotion().id() == second.promotion().id()) continue;
                if (second.promotion().startsAt() == null || second.promotion().endsAt() == null
                        || !overlaps(first.promotion(), second.promotion())) continue;
                var sharedProducts = new HashSet<>(first.productIds());
                sharedProducts.retainAll(second.productIds());
                if (!sharedProducts.isEmpty()) {
                    errors.add("Promotions " + first.promotion().id() + " and " + second.promotion().id()
                            + " overlap for product(s) " + sharedProducts);
                }
            }
        }
    }

    private List<ProductPrice> targetProducts(int storeId, PromotionRow promotion) {
        return repository.targetProducts(storeId, promotion.layoutId(), promotion.type(),
                promotion.blockNo(), promotion.productId());
    }

    private void requireTarget(int storeId, long campaignId, PromotionType type, Integer productId,
            long layoutId, int blockNo) {
        if (!repository.isBundleLayout(storeId, campaignId, layoutId)) {
            throw new ApiException(404, "Layout B not found");
        }
        List<ProductPrice> products = repository.targetProducts(storeId, layoutId, type, blockNo, productId);
        if (type == PromotionType.PRODUCT && (productId == null || products.size() != 1
                || products.get(0).productId() != productId)) {
            throw new ApiException(409, "Product promotion must target a product in the PROMOTION placement");
        }
        if (type == PromotionType.BUNDLE && products.size() < 2) {
            throw new ApiException(409, "Bundle promotion must target a BUNDLE block with at least two products");
        }
    }

    private static PromotionPricing.Price price(PromotionRow promotion, List<ProductPrice> products) {
        BigDecimal reference = products.stream().map(ProductPrice::sellingPrice).reduce(BigDecimal.ZERO, BigDecimal::add);
        PromotionPricing.DiscountType type = PromotionPricing.DiscountType.valueOf(promotion.discountType().name());
        return PromotionPricing.calculate(reference, type, promotion.discountValue());
    }

    private static BigDecimal totalCost(List<ProductPrice> products) {
        return products.stream().map(ProductPrice::costPrice).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static void validateRequest(PromotionType type, Integer productId, long layoutId, int blockNo,
            PromotionDiscountType discountType, BigDecimal value, Instant startsAt, Instant endsAt,
            boolean allowBelowCost, String belowCostReason) {
        if (type == null || discountType == null || value == null || startsAt == null || endsAt == null) {
            throw new ApiException(400, "Promotion fields are required");
        }
        if (layoutId < 1 || blockNo < 1) throw new ApiException(400, "Promotion layout and block must be positive");
        if (!startsAt.isBefore(endsAt)) throw new ApiException(400, "Promotion endsAt must be after startsAt");
        if (value.signum() < 0) throw new ApiException(400, "Promotion discountValue must be non-negative");
        boolean validDiscount = type == PromotionType.PRODUCT
                ? productId != null && productId > 0
                    && (discountType == PromotionDiscountType.PERCENT
                        || discountType == PromotionDiscountType.FIXED_AMOUNT)
                : productId == null
                    && (discountType == PromotionDiscountType.PERCENT
                        || discountType == PromotionDiscountType.FIXED_PRICE);
        if (!validDiscount) throw new ApiException(400, "Promotion type, productId and discountType do not match");
        if (discountType == PromotionDiscountType.PERCENT
                && value.setScale(2, java.math.RoundingMode.HALF_UP).compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new ApiException(400, "Percent discount must be between 0 and 100");
        }
        if (allowBelowCost && blank(belowCostReason)) {
            throw new ApiException(400, "belowCostReason is required when allowBelowCost is true");
        }
    }

    private static void requireDraft(CampaignState campaign) {
        if (!"DRAFT".equals(campaign.status())) {
            throw new ApiException(409, "Promotions can only be changed on a DRAFT campaign");
        }
    }

    private static boolean overlaps(PromotionRow first, PromotionRow second) {
        return first.startsAt().isBefore(second.endsAt()) && second.startsAt().isBefore(first.endsAt());
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static ApiException invalid(List<String> errors) {
        return new ApiException(409, "Promotion validation failed: " + String.join("; ", errors),
                "PROMOTION_VALIDATION_FAILED");
    }

    private static int actorId(Jwt jwt) {
        return Integer.parseInt(jwt.getSubject());
    }

    private static PromotionView view(PromotionRow row) {
        return new PromotionView(row.id(), row.campaignId(), row.type(), row.productId(), row.layoutId(),
                row.blockNo(), row.discountType(), row.discountValue(), row.referencePrice(), row.referenceCost(),
                row.finalPrice(), row.startsAt(), row.endsAt(), row.allowBelowCost(), row.belowCostReason(),
                row.approvedBy(), row.activatedAt(), row.version());
    }

    private record Offer(PromotionRow promotion, List<Integer> productIds) {}
}
