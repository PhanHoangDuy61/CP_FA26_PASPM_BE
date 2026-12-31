package vn.edu.fpt.paspm.storefront.cart;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.storefront.StorefrontBundleService;
import vn.edu.fpt.paspm.storefront.StorefrontContracts.PublicStore;
import vn.edu.fpt.paspm.storefront.StorefrontRepository;
import vn.edu.fpt.paspm.storefront.StorefrontRepository.AvailabilityRow;
import vn.edu.fpt.paspm.storefront.StorefrontRepository.StoreRow;
import vn.edu.fpt.paspm.storefront.StorefrontContracts.PromotionOffer;
import vn.edu.fpt.paspm.storefront.cart.CartContracts.BundleAddResult;
import vn.edu.fpt.paspm.storefront.cart.CartContracts.BundleComponentResult;
import vn.edu.fpt.paspm.storefront.cart.CartContracts.CartLineState;
import vn.edu.fpt.paspm.storefront.cart.CartContracts.CartLineView;
import vn.edu.fpt.paspm.storefront.cart.CartContracts.CartView;
import vn.edu.fpt.paspm.storefront.cart.CartRepository.Cart;
import vn.edu.fpt.paspm.storefront.cart.CartRepository.Event;
import vn.edu.fpt.paspm.storefront.cart.CartRepository.Line;
import vn.edu.fpt.paspm.utility.UtilityTimeZone;

@Service
public class CartService {
    private static final int MAX_QUANTITY = 99;
    private static final BigDecimal EMPTY_SUBTOTAL = BigDecimal.ZERO.setScale(2);

    private final CartRepository carts;
    private final StorefrontRepository storefront;
    private final UtilityTimeZone timeZone;
    private final StorefrontBundleService bundles;

    CartService(CartRepository carts, StorefrontRepository storefront, UtilityTimeZone timeZone,
            StorefrontBundleService bundles) {
        this.carts = carts;
        this.storefront = storefront;
        this.timeZone = timeZone;
        this.bundles = bundles;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CartView get(String slug, int customerId) {
        StoreRow store = requireStore(slug);
        return view(store, carts.find(store.id(), customerId), timeZone.today());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CartView add(String slug, int customerId, long version, int productId, int quantity) {
        carts.lockCustomer(customerId);
        StoreRow store = requireStore(slug);
        LocalDate today = timeZone.today();
        AvailabilityRow stock = requireActiveProduct(store, productId, today);
        Cart cart = carts.find(store.id(), customerId);
        checkVersion(cart, version);
        Line line = cart == null ? null : carts.lineByProduct(store.id(), cart.id(), productId);
        long target = (line == null ? 0L : line.quantity()) + quantity;
        checkQuantity(target, stock);
        if (cart == null) cart = carts.create(store.id(), customerId);
        if (line == null) {
            carts.insertLine(store.id(), cart.id(), productId, (int) target);
        } else {
            carts.updateQuantity(store.id(), cart.id(), line.id(), (int) target);
        }
        return changed(store, customerId, cart, Event.ITEM_ADDED, today);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = BundleRejected.class)
    public BundleAddResult addBundle(String slug, int customerId, long version, String key) {
        carts.lockCustomer(customerId);
        StoreRow store = storefront.publicStoreForUpdate(slug);
        if (store == null) throw new ApiException(404, "Storefront not found");
        var bundle = bundles.resolve(store.id(), key);
        Cart cart = carts.find(store.id(), customerId);
        checkVersion(cart, version);
        LocalDate today = timeZone.today();
        Instant now = Instant.now();
        Map<Integer, AvailabilityRow> stock = storefront.availability(store.id(), bundle.productIds(), today);
        Map<Integer, Line> existing = cart == null ? Map.of() : carts.lines(store.id(), cart.id()).stream()
                .collect(Collectors.toMap(Line::productId, Function.identity()));
        List<BundleComponentResult> components = bundle.productIds().stream()
                .map(productId -> bundleComponent(productId, stock.get(productId), existing.get(productId)))
                .toList();
        int total = components.stream().mapToInt(BundleComponentResult::added).sum();
        if (total == 0) {
            carts.recordBundle(store.id(), cart == null ? null : cart.id(), bundle, 0);
            throw new BundleRejected(components);
        }

        if (cart == null) cart = carts.create(store.id(), customerId);
        for (BundleComponentResult component : components) {
            if (component.added() == 0) continue;
            Line line = existing.get(component.productId());
            if (line == null) {
                carts.insertLine(store.id(), cart.id(), component.productId(), component.added(), true);
            } else {
                carts.addBundleToLine(store.id(), cart.id(), line.id(), line.quantity() + component.added());
            }
        }
        Long promotionId = storefront.activeBundlePromotionId(store.id(), bundle.campaignId(),
                bundle.layoutId(), bundle.blockNo(), now);
        carts.insertBundleGroup(store.id(), cart.id(), bundle, promotionId, components);
        carts.advanceVersion(store.id(), cart.id());
        carts.recordBundle(store.id(), cart.id(), bundle, total);
        return new BundleAddResult(view(store, carts.find(store.id(), customerId), today), components);
    }

    private static BundleComponentResult bundleComponent(int productId, AvailabilityRow stock, Line line) {
        int quantity = line == null ? 0 : line.quantity();
        long available = stock == null || !stock.productActive() ? 0 : stock.sellableQuantity();
        long increment = Math.min(Math.max(0, available - quantity), MAX_QUANTITY - quantity);
        return new BundleComponentResult(productId, 1, (int) Math.min(1, increment));
    }

    static final class BundleRejected extends ApiException {
        private final List<BundleComponentResult> components;

        BundleRejected(List<BundleComponentResult> components) {
            super(409, "No bundle component can be added", "BUNDLE_ADD_REJECTED");
            this.components = components;
        }

        List<BundleComponentResult> components() {
            return components;
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CartView changeQuantity(String slug, int customerId, long version, long itemId, int quantity) {
        carts.lockCustomer(customerId);
        StoreRow store = requireStore(slug);
        Cart cart = carts.find(store.id(), customerId);
        Line line = requireLine(store, cart, itemId);
        checkVersion(cart, version);
        LocalDate today = timeZone.today();
        if (quantity == line.quantity()) return view(store, cart, today);
        if (quantity > line.quantity()) {
            checkQuantity(quantity, requireActiveProduct(store, line.productId(), today));
        }
        carts.updateQuantity(store.id(), cart.id(), line.id(), quantity);
        if (quantity < line.quantity()) {
            carts.reconcileBundleComponents(store.id(), cart.id(), line.productId(), quantity);
        }
        return changed(store, customerId, cart, Event.ITEM_QUANTITY_CHANGED, today);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CartView remove(String slug, int customerId, long version, long itemId) {
        carts.lockCustomer(customerId);
        StoreRow store = requireStore(slug);
        Cart cart = carts.find(store.id(), customerId);
        Line line = requireLine(store, cart, itemId);
        checkVersion(cart, version);
        carts.deleteLine(store.id(), cart.id(), line.id());
        carts.reconcileBundleComponents(store.id(), cart.id(), line.productId(), 0);
        return changed(store, customerId, cart, Event.ITEM_REMOVED, timeZone.today());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CartView clear(String slug, int customerId, long version) {
        carts.lockCustomer(customerId);
        StoreRow store = requireStore(slug);
        Cart cart = carts.find(store.id(), customerId);
        checkVersion(cart, version);
        LocalDate today = timeZone.today();
        if (cart == null || carts.clear(store.id(), cart.id()) == 0) return view(store, cart, today);
        carts.clearBundleContributions(store.id(), cart.id());
        return changed(store, customerId, cart, Event.CART_CLEARED, today);
    }

    /** Checkout holds the customer lock and has already matched the quote to this cart version. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void consumeOrderCart(int storeId, long cartId) {
        carts.clear(storeId, cartId);
        carts.deleteBundleGroups(storeId, cartId);
        carts.advanceVersion(storeId, cartId);
    }

    private StoreRow requireStore(String slug) {
        StoreRow store = storefront.publicStore(slug);
        if (store == null) throw new ApiException(404, "Storefront not found");
        return store;
    }

    private void checkVersion(Cart cart, long expectedVersion) {
        long actualVersion = cart == null ? 0 : cart.version();
        if (actualVersion != expectedVersion) {
            throw new ApiException(409, "Cart version changed; reload the cart", "CART_VERSION_CONFLICT");
        }
    }

    private Line requireLine(StoreRow store, Cart cart, long itemId) {
        Line line = cart == null ? null : carts.lineById(store.id(), cart.id(), itemId);
        if (line == null) throw new ApiException(404, "Cart item not found");
        return line;
    }

    private AvailabilityRow requireActiveProduct(StoreRow store, int productId, LocalDate today) {
        AvailabilityRow stock = storefront.availability(store.id(), List.of(productId), today).get(productId);
        if (stock == null || !stock.productActive()) throw new ApiException(404, "Product not found");
        return stock;
    }

    private void checkQuantity(long quantity, AvailabilityRow stock) {
        if (quantity > MAX_QUANTITY) {
            throw new ApiException(409, "A cart can hold at most 99 units per product", "CART_QUANTITY_LIMIT");
        }
        if (quantity > stock.sellableQuantity()) {
            throw new ApiException(409, "Insufficient sellable stock", "INSUFFICIENT_SELLABLE_STOCK");
        }
    }

    private CartView changed(StoreRow store, int customerId, Cart cart, Event event, LocalDate today) {
        carts.recordChange(store.id(), cart.id(), event);
        return view(store, carts.find(store.id(), customerId), today);
    }

    private CartView view(StoreRow store, Cart cart, LocalDate today) {
        PublicStore publicStore = store.toPublic();
        if (cart == null) return new CartView(null, publicStore, 0, "VND", null,
                List.of(), EMPTY_SUBTOTAL, EMPTY_SUBTOTAL);
        List<Line> rows = carts.lines(store.id(), cart.id());
        Map<Integer, AvailabilityRow> inventory = storefront.availability(store.id(),
                rows.stream().map(Line::productId).toList(), today);
        Instant now = Instant.now();
        Map<Integer, BigDecimal> discounts = new java.util.HashMap<>();
        Map<Integer, Integer> bundleUnits = new java.util.HashMap<>();
        Map<Integer, Line> linesByProduct = rows.stream()
                .collect(Collectors.toMap(Line::productId, Function.identity()));
        for (CartRepository.BundleGroup group : carts.bundleGroups(store.id(), cart.id(), now)) {
            if (!eligible(group, linesByProduct)) continue;
            Map<Integer, BigDecimal> allocation = allocateBundlePriceDifference(group, linesByProduct);
            allocation.forEach((productId, amount) -> discounts.merge(productId, amount, BigDecimal::add));
            group.components().forEach(component -> bundleUnits.merge(component.productId(),
                    component.addedQuantity(), Integer::sum));
        }
        Map<Integer, PromotionOffer> productPromotions = storefront.activeProductPromotions(store.id(),
                rows.stream().map(Line::productId).toList(), now);
        for (Line line : rows) {
            if (line.price() == null) continue;
            PromotionOffer offer = productPromotions.get(line.productId());
            if (offer == null) continue;
            int independentQuantity = Math.max(0, line.quantity() - bundleUnits.getOrDefault(line.productId(), 0));
            if (independentQuantity > 0) {
                discounts.merge(line.productId(),
                        line.price().subtract(offer.promotionalPrice()).multiply(BigDecimal.valueOf(independentQuantity)), BigDecimal::add);
            }
        }
        List<CartLineView> items = rows.stream()
                .map(line -> lineView(line, inventory.get(line.productId()),
                        discounts.getOrDefault(line.productId(), EMPTY_SUBTOTAL))).toList();
        BigDecimal subtotal = EMPTY_SUBTOTAL;
        BigDecimal savings = EMPTY_SUBTOTAL;
        for (CartLineView item : items) {
            savings = savings.add(item.discountAmount());
            if (subtotal == null || item.lineTotal() == null) {
                subtotal = null;
                continue;
            }
            subtotal = subtotal.add(item.lineTotal());
        }
        return new CartView(cart.id(), publicStore, cart.version(), "VND", cart.updatedAt(), items,
                subtotal, savings.setScale(2, RoundingMode.HALF_UP));
    }

    private static CartLineView lineView(Line line, AvailabilityRow stock, BigDecimal discount) {
        if (stock == null || !stock.productActive() || line.price() == null) {
            return new CartLineView(line.id(), line.productId(), null, null, null, line.quantity(),
                    null, EMPTY_SUBTOTAL, null, CartLineState.NO_LONGER_AVAILABLE, line.fromBundle());
        }
        CartLineState state = stock.sellableQuantity() > 0 ? CartLineState.AVAILABLE : CartLineState.OUT_OF_STOCK;
        BigDecimal lineDiscount = discount.setScale(2, RoundingMode.HALF_UP);
        BigDecimal lineTotal = line.price().multiply(BigDecimal.valueOf(line.quantity()))
                .subtract(lineDiscount).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        return new CartLineView(line.id(), line.productId(), line.name(), line.imageUrl(), line.unit(), line.quantity(),
                line.price(), lineDiscount.max(EMPTY_SUBTOTAL), lineTotal, state, line.fromBundle());
    }

    private static boolean eligible(CartRepository.BundleGroup group, Map<Integer, Line> linesByProduct) {
        return group.complete() && group.activePrice() != null
                && !group.components().isEmpty()
                && group.components().stream().allMatch(component -> component.productActive()
                        && component.requiredQuantity() == component.addedQuantity()
                        && linesByProduct.containsKey(component.productId())
                        && linesByProduct.get(component.productId()).price() != null);
    }

    private static Map<Integer, BigDecimal> allocateBundlePriceDifference(CartRepository.BundleGroup group,
            Map<Integer, Line> linesByProduct) {
        BigDecimal totalReference = group.components().stream().map(component ->
                linesByProduct.get(component.productId()).price()
                        .multiply(BigDecimal.valueOf(component.addedQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal difference = totalReference.subtract(group.activePrice()).setScale(2, RoundingMode.HALF_UP);
        if (difference.signum() == 0) return Map.of();
        BigDecimal amountToAllocate = difference.abs();
        boolean zeroReference = totalReference.signum() == 0;
        BigDecimal denominator = zeroReference ? BigDecimal.valueOf(group.components().stream()
                .mapToInt(CartRepository.BundleComponent::addedQuantity).sum()) : totalReference;
        var shares = new java.util.ArrayList<DiscountShare>();
        BigDecimal allocated = BigDecimal.ZERO;
        for (CartRepository.BundleComponent component : group.components()) {
            BigDecimal reference = linesByProduct.get(component.productId()).price()
                    .multiply(BigDecimal.valueOf(component.addedQuantity()));
            BigDecimal weight = zeroReference ? BigDecimal.valueOf(component.addedQuantity()) : reference;
            BigDecimal exact = amountToAllocate.multiply(weight).divide(denominator, MathContext.DECIMAL128);
            BigDecimal roundedDown = exact.setScale(2, RoundingMode.DOWN);
            shares.add(new DiscountShare(component.productId(), roundedDown, exact.subtract(roundedDown)));
            allocated = allocated.add(roundedDown);
        }
        int remainingCents = amountToAllocate.subtract(allocated).movePointRight(2).intValueExact();
        shares.sort(java.util.Comparator.comparing(DiscountShare::remainder).reversed()
                .thenComparingInt(DiscountShare::productId));
        var result = new java.util.LinkedHashMap<Integer, BigDecimal>();
        for (int i = 0; i < shares.size(); i++) {
            DiscountShare share = shares.get(i);
            BigDecimal amount = share.amount().add(i < remainingCents
                    ? new BigDecimal("0.01") : BigDecimal.ZERO);
            result.put(share.productId(), difference.signum() > 0 ? amount : amount.negate());
        }
        return Map.copyOf(result);
    }

    private record DiscountShare(int productId, BigDecimal amount, BigDecimal remainder) {}
}
