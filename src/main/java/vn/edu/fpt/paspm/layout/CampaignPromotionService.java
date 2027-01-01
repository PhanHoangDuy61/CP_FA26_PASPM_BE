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
import vn.edu.fpt.paspm.storefront.StorefrontRepository;
import vn.edu.fpt.paspm.utility.UtilityTimeZone;
import static vn.edu.fpt.paspm.layout.PromotionContracts.*;
import static vn.edu.fpt.paspm.layout.PromotionRepository.*;

@Service
public class CampaignPromotionService {
    private final CatalogAccess access;
    private final PromotionRepository repository;
    private final StorefrontRepository storefront;
    private final UtilityTimeZone timeZone;

    CampaignPromotionService(CatalogAccess access, PromotionRepository repository,
            StorefrontRepository storefront, UtilityTimeZone timeZone) {
        this.access = access;
        this.repository = repository;
        this.storefront = storefront;
        this.timeZone = timeZone;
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
        CampaignState campaign = repository.campaign(store, campaignId, true);
        requireDraft(campaign);
        validateRequest(request.type(), request.productId(), request.layoutId(), request.blockNo(),
                request.discountType(), request.discountValue(), request.startsAt(), request.endsAt(),
                request.allowBelowCost(), request.belowCostReason());
        requireTarget(store, campaignId, campaign, request.type(), request.productId(), request.layoutId(), request.blockNo());
        long id = repository.insert(store, campaignId, request, actor);
        return view(repository.promotion(store, campaignId, id, false));
    }

    @Transactional
    public PromotionView update(Jwt jwt, long campaignId, long promotionId, UpdatePromotionRequest request) {
        int store = access.currentStoreId(jwt);
        int actor = actorId(jwt);
        repository.lockStore(store);
        CampaignState campaign = repository.campaign(store, campaignId, true);
        requireDraft(campaign);
        PromotionRow current = repository.promotion(store, campaignId, promotionId, true);
        if (current.version() != request.expectedVersion()) {
            throw new ApiException(409, "Campaign promotion version is stale");
        }
        validateRequest(request.type(), request.productId(), request.layoutId(), request.blockNo(),
                request.discountType(), request.discountValue(), request.startsAt(), request.endsAt(),
                request.allowBelowCost(), request.belowCostReason());
        requireTarget(store, campaignId, campaign, request.type(), request.productId(), request.layoutId(), request.blockNo());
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
    public PromotionCheck check(Jwt jwt, long campaignId, Long layoutId) {
        int store = access.currentStoreId(jwt);
        CampaignState campaign = repository.campaign(store, campaignId, false);
        if (layoutId != null && repository.layoutRole(store, campaignId, layoutId) == null) {
            throw new ApiException(404, "Layout not found");
        }
        Long selected = layoutId == null ? campaign.selectedLayoutId() : layoutId;
        return check(store, campaignId, campaign, selected, offersForSelection(store, campaignId, campaign, selected), null);
    }

    void requirePublishable(int storeId, long campaignId, long selectedLayoutId) {
        CampaignState campaign = repository.campaign(storeId, campaignId, false);
        List<PromotionRow> offers = offersForSelection(storeId, campaignId, campaign, selectedLayoutId);
        requireValid(check(storeId, campaignId, campaign, selectedLayoutId, offers, null));
    }

    void activate(int storeId, long campaignId, long selectedLayoutId, int actorId, boolean confirmBelowCost) {
        CampaignState campaign = repository.campaign(storeId, campaignId, false);
        List<PromotionRow> promotions = offersForSelection(storeId, campaignId, campaign, selectedLayoutId);
        requireValid(check(storeId, campaignId, campaign, selectedLayoutId, promotions, null));
        Instant activatedAt = Instant.now();
        for (PromotionRow promotion : promotions) {
            if (promotion.referencePrice() != null) continue;
            List<ProductPrice> products = targetProducts(storeId, promotion);
            PromotionPricing.Price price = price(promotion, products);
            boolean belowCost = price.finalPrice().compareTo(totalCost(products)) < 0;
            PromotionPricing.requireCostFloor(targetName(promotion, products), price.finalPrice(), totalCost(products),
                    true, confirmBelowCost, promotion.allowBelowCost(), promotion.belowCostReason());
            repository.freeze(storeId, promotion, price.referencePrice(), totalCost(products),
                    price.finalPrice(), activatedAt, belowCost ? actorId : null);
        }
    }

    void requireRestorable(int storeId, long campaignId, long selectedLayoutId) {
        CampaignState campaign = repository.campaign(storeId, campaignId, false);
        if (!campaign.layoutScoped()) return; // Preserve legacy rollback behavior.
        List<PromotionRow> offers = repository.promotionsForLayout(storeId, campaignId, selectedLayoutId);
        requireValid(check(storeId, campaignId, campaign, selectedLayoutId, offers, Instant.now()));
    }

    private List<PromotionRow> offersForSelection(int storeId, long campaignId, CampaignState campaign, Long layoutId) {
        if (campaign.layoutScoped() && layoutId != null) {
            return repository.promotionsForLayout(storeId, campaignId, layoutId);
        }
        return repository.promotions(storeId, campaignId);
    }

    private PromotionCheck check(int storeId, long campaignId, CampaignState campaign, Long layoutId,
            List<PromotionRow> promotions, Instant restorationTime) {
        if (promotions.isEmpty()) return new PromotionCheck(true, List.of());
        Set<String> errors = new LinkedHashSet<>();
        String role = layoutId == null ? null : repository.layoutRole(storeId, campaignId, layoutId);
        if (!campaign.layoutScoped()) {
            if (!"B".equals(role) || promotions.stream().anyMatch(p -> p.layoutId() != layoutId)) {
                errors.add("All promotions must target the selected Layout B revision");
            }
        } else if (role == null) {
            errors.add("Choose a layout before validating its promotions");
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
            if (campaign.layoutScoped()) {
                if (promotion.type() == PromotionType.BUNDLE && (!"B".equals(role) || products.size() > 4)) {
                    errors.add("Promotion " + promotion.id()
                            + " must target a Layout B BUNDLE block with two to four products");
                    continue;
                }
                if (!sellable(storeId, products)) {
                    errors.add("Promotion " + promotion.id() + " contains a product that is not sellable");
                    continue;
                }
            }
            if (restorationTime != null) {
                checkFrozenPrice(promotion, errors);
                continue;
            }
            try {
                PromotionPricing.Price price = price(promotion, products);
                BigDecimal cost = totalCost(products);
                if (price.finalPrice().compareTo(cost) < 0
                        && (!promotion.allowBelowCost() || blank(promotion.belowCostReason()))) {
                    errors.add("Promotion for " + targetName(promotion, products)
                            + " is below cost and requires Store Admin approval and a reason");
                }
            } catch (ApiException exception) {
                errors.add("Promotion " + promotion.id() + ": " + exception.getMessage());
            }
        }
        checkOverlaps(storeId, campaignId, promotions, targets, errors, restorationTime);
        return new PromotionCheck(errors.isEmpty(), List.copyOf(errors));
    }

    private static void checkFrozenPrice(PromotionRow promotion, Set<String> errors) {
        if (promotion.referencePrice() == null || promotion.referenceCost() == null
                || promotion.finalPrice() == null || promotion.activatedAt() == null) {
            errors.add("Promotion " + promotion.id() + " has no frozen activation price");
        } else if (promotion.finalPrice().compareTo(promotion.referenceCost()) < 0
                && (promotion.approvedBy() == null || !promotion.allowBelowCost() || blank(promotion.belowCostReason()))) {
            errors.add("Promotion " + promotion.id() + " is missing its frozen below-cost approval");
        }
    }

    private void checkOverlaps(int storeId, long campaignId, List<PromotionRow> current,
            List<List<Integer>> currentTargets, Set<String> errors, Instant restorationTime) {
        var offers = new ArrayList<Offer>();
        for (int i = 0; i < current.size(); i++) {
            PromotionRow promotion = current.get(i);
            if (restorationTime == null || promotion.endsAt() != null && promotion.endsAt().isAfter(restorationTime)) {
                offers.add(new Offer(promotion, currentTargets.get(i)));
            }
        }
        if (restorationTime == null) {
            for (PromotionRow external : repository.publishablePromotions(storeId, campaignId)) {
                offers.add(new Offer(external, repository.componentProductIds(storeId, external)));
            }
        }
        // Rollback atomically replaces the current active campaign. Only overlaps
        // within the restored layout can stack after the transition.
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

    private void requireTarget(int storeId, long campaignId, CampaignState campaign, PromotionType type,
            Integer productId, long layoutId, int blockNo) {
        String role = repository.layoutRole(storeId, campaignId, layoutId);
        if (!"B".equals(role) && !(campaign.layoutScoped() && type == PromotionType.PRODUCT && "A".equals(role))) {
            throw new ApiException(404, type == PromotionType.BUNDLE || !campaign.layoutScoped()
                    ? "Layout B not found" : "Layout not found");
        }
        if (campaign.layoutScoped() && type == PromotionType.PRODUCT
                && !repository.ownsProduct(storeId, productId)) {
            throw new ApiException(404, "Product not found");
        }
        List<ProductPrice> products = repository.targetProducts(storeId, layoutId, type, blockNo, productId);
        if (type == PromotionType.PRODUCT && (productId == null || products.size() != 1
                || products.get(0).productId() != productId)) {
            throw new ApiException(409, "Product promotion must target a product in the PROMOTION placement");
        }
        if (type == PromotionType.BUNDLE && products.size() < 2) {
            throw new ApiException(409, "Bundle promotion must target a BUNDLE block with at least two products");
        }
        if (campaign.layoutScoped()) {
            if (type == PromotionType.BUNDLE && products.size() > 4) {
                throw new ApiException(409, "Bundle promotion must target a BUNDLE block with at most four products");
            }
            if (!sellable(storeId, products)) {
                throw new ApiException(409, "A promotion product is not sellable");
            }
        }
    }

    private static String targetName(PromotionRow promotion, List<ProductPrice> products) {
        String names = products.stream().map(ProductPrice::name)
                .collect(java.util.stream.Collectors.joining(", "));
        return promotion.type() == PromotionType.BUNDLE ? "Bundle (" + names + ")" : names;
    }

    private boolean sellable(int storeId, List<ProductPrice> products) {
        List<Integer> ids = products.stream().map(ProductPrice::productId).toList();
        var availability = storefront.availability(storeId, ids, timeZone.today());
        return ids.stream().allMatch(id -> {
            var row = availability.get(id);
            return row != null && row.productActive() && !row.missingRequiredExpiry() && row.sellableQuantity() > 0;
        });
    }

    private static void requireValid(PromotionCheck result) {
        if (!result.valid()) throw invalid(result.errors());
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
