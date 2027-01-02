package vn.edu.fpt.paspm.storefront;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.storefront.personalisation.SuggestionRepository;
import vn.edu.fpt.paspm.storefront.personalisation.SuggestionRules;
import vn.edu.fpt.paspm.utility.UtilityTimeZone;
import static vn.edu.fpt.paspm.storefront.StorefrontContracts.*;
import static vn.edu.fpt.paspm.storefront.StorefrontRepository.*;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class ShelfService {
    static final int HOME_LIMIT = 3;
    private final StorefrontService storefront;
    private final StorefrontRepository repository;
    private final SuggestionRepository data;
    private final UtilityTimeZone zone;

    ShelfService(StorefrontService storefront, StorefrontRepository repository, SuggestionRepository data,
                 UtilityTimeZone zone) {
        this.storefront = storefront;
        this.repository = repository;
        this.data = data;
        this.zone = zone;
    }

    private record Shelf(Integer category, String name, ShelfType type, List<ProductRow> rows, BigDecimal total) {}

    public List<CategoryShelf> categories(String slug, Integer viewed, Integer customer,
                                         List<Integer> skip, boolean standalone) {
        var store = storefront.requirePublicStore(slug);
        boolean home = viewed == null && customer == null;
        var starts = starts(store.id(), viewed, customer);
        if (!home && starts.isEmpty()) return List.of();
        var active = repository.activeLayout(store.id());
        Integer snapshot = active == null || active.snapshotId() == 0
                ? repository.newestReadySnapshot(store.id()) : Integer.valueOf(active.snapshotId());
        var today = zone.today();
        var candidates = repository.shelfProducts(store.id(), snapshot == null ? today : null);
        var categories = new LinkedHashSet<Integer>();
        var counts = new HashMap<Integer,Integer>();
        var categoryOf = new HashMap<Integer,Integer>();
        for (var row : candidates) {
            categoryOf.put(row.id(), row.categoryId());
            counts.merge(row.categoryId(), 1, Integer::sum);
        }
        for (int id : starts) if (categoryOf.containsKey(id)) categories.add(categoryOf.get(id));
        if (!home && categories.isEmpty()) return List.of();
        var excluded = new HashSet<>(starts);
        excluded.addAll(skip);
        if (!home && !standalone && active != null && "READY".equals(active.status())) {
            var layout = storefront.activeHome(store, active, false);
            excluded.addAll(placed(layout, starts, viewed == null));
            if (viewed != null) excluded.addAll(comboMembers(layout, viewed));
        }
        var eligible = candidates.stream().filter(row -> !excluded.contains(row.id())
                && (home || categories.contains(row.categoryId()))).toList();
        var stock = repository.availability(store.id(), eligible.stream().map(ProductRow::id).toList(), today);
        var groups = new LinkedHashMap<Integer,List<ProductRow>>();
        for (var row : eligible) {
            var available = stock.get(row.id());
            if (available != null && available.productActive() && available.sellableQuantity() > 0
                    && !available.missingRequiredExpiry()) {
                groups.computeIfAbsent(row.categoryId(), ignored -> new ArrayList<>()).add(row);
            }
        }
        if (home) groups.values().removeIf(rows -> rows.size() < 4);
        if (groups.size() < (home ? 2 : 1)) return List.of();
        Map<Integer,BigDecimal> totals = snapshot == null ? Map.of() : repository.shelfTotals(store.id(), snapshot);
        // Stable sorting preserves SQL name and ID ties, or the cold-start order when there is no snapshot.
        if (snapshot != null) groups.values().forEach(rows -> rows.sort(Comparator.comparing(
                (ProductRow row) -> totals.getOrDefault(row.id(), BigDecimal.ZERO)).reversed()));
        List<Shelf> selected;
        if (home) {
            var highlighted = new HashSet<Integer>();
            if (active == null) {
                for (String key : List.of("PUSH_PRIORITY", "SEASONAL")) {
                    repository.highlightProducts(store.id(), today, key).forEach(p -> highlighted.add(p.id()));
                }
            }
            var ranked = groups.values().stream();
            if (active == null && snapshot == null) {
                var timely = new HashSet<>(repository.timelyProducts(store.id(), today));
                ranked = ranked.sorted(Comparator.<List<ProductRow>>comparingLong(rows ->
                        rows.stream().filter(row -> timely.contains(row.id())).count())
                        .thenComparingInt(List::size).reversed());
            }
            selected = ranked.map(rows -> {
                var first = rows.get(0);
                var total = rows.stream().map(row -> totals.getOrDefault(row.id(), BigDecimal.ZERO))
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                var distinct = rows.stream().filter(row -> !highlighted.contains(row.id())).toList();
                var visible = distinct.size() >= 4 ? distinct : rows;
                return new Shelf(first.categoryId(), first.categoryName(), ShelfType.CATEGORY,
                        visible.stream().limit(8).toList(), total);
            }).sorted(Comparator.comparing(Shelf::total).reversed()).limit(HOME_LIMIT).toList();
        } else {
            var rows = rotate(categories, groups);
            var first = rows.get(0);
            int size = repository.publicProductCount(store.id());
            boolean dominant = rows.stream().anyMatch(row -> counts.get(row.categoryId()) * 2 > size);
            ShelfType type = dominant ? ShelfType.MORE_FROM_STORE : viewed == null ? ShelfType.CART : ShelfType.MORE_IN;
            selected = List.of(new Shelf(viewed == null ? null : first.categoryId(),
                    viewed == null ? null : first.categoryName(), type, rows, BigDecimal.ZERO));
        }
        var shown = selected.stream().flatMap(group -> group.rows.stream()).map(ProductRow::id).toList();
        var offers = repository.activeProductPromotions(store.id(), shown, Instant.now());
        return selected.stream().map(group -> new CategoryShelf(group.category, group.name, group.type,
                storefront.cards(group.rows, stock, offers))).toList();
    }

    private static List<ProductRow> rotate(Set<Integer> categories, Map<Integer,List<ProductRow>> groups) {
        var result = new ArrayList<ProductRow>();
        for (int round = 0; round < 8; round++) {
            for (int category : categories) {
                var rows = groups.get(category);
                if (rows != null && round < rows.size()) result.add(rows.get(round));
                if (result.size() == 8) return result;
            }
        }
        return result;
    }

    private List<Integer> starts(int store, Integer viewed, Integer customer) {
        if (viewed == null) return customer == null ? List.of() : data.cart(store, customer);
        if (repository.activeProduct(store, viewed) == null) throw new ApiException(404, "Product not found");
        return List.of(viewed);
    }

    public List<ProductCard> related(String slug, Integer viewed, Integer customer) {
        var store = storefront.requirePublicStore(slug);
        int id = store.id();
        var seeds = starts(id, viewed, customer);
        if (seeds.isEmpty()) return List.of();
        var active = repository.activeLayout(id);
        if (active == null || active.snapshotId() == 0 || !"READY".equals(active.status())) return List.of();
        var layout = storefront.activeHome(store, active, false);
        if (!placed(layout, seeds, viewed == null).isEmpty()) return List.of();
        var groups = data.groups(id, active.campaignId());
        if (groups.isEmpty()) return List.of();
        var excluded = new ArrayList<Integer>();
        if (viewed != null) {
            excluded.addAll(comboMembers(layout, viewed));
            if (customer != null) excluded.addAll(data.cart(id, customer));
        }
        var rows = new HashMap<Integer,ProductRow>();
        for (var row : repository.activeProductsByCategory(id)) rows.put(row.id(), row);
        var stock = repository.availability(id, List.copyOf(rows.keySet()), zone.today());
        var weights = data.frozen(id, active.snapshotId());
        var items = new HashMap<Integer,SuggestionRules.Item>();
        for (var row : rows.values()) {
            var a = stock.get(row.id());
            var w = weights.getOrDefault(row.id(), new SuggestionRepository.Frozen(BigDecimal.ONE, 0));
            items.put(row.id(), new SuggestionRules.Item(row.id(), row.name(), row.categoryId(), row.categoryName(),
                    a != null && a.productActive() && a.sellableQuantity() > 0 && !a.missingRequiredExpiry(),
                    w.weight(), w.baskets()));
        }
        boolean borrow = switch (store.industry()) { case ELECTRONICS, OTHER -> false; default -> true; };
        var ids = SuggestionRules.fallback(items, data.groups(id, active.campaignId(), true), groups, seeds, excluded, borrow);
        return storefront.cards(ids.stream().map(rows::get).toList(), stock,
                repository.activeProductPromotions(id, ids, Instant.now()));
    }

    /** Match productCombos: only the first four visible combos containing this product. */
    private static List<Integer> comboMembers(HomeView home, int viewed) {
        return home.zones().stream().flatMap(zone -> zone.placements().stream())
                .filter(block -> "BUNDLE".equals(block.type()))
                .filter(block -> block.products().stream().anyMatch(p -> p.productId() == viewed)
                        && block.products().stream().anyMatch(p -> p.productId() != viewed))
                .limit(4).flatMap(block -> block.products().stream()).map(ProductCard::productId).distinct().toList();
    }

    /** Mirror the public placement selectors, including legacy single-item FBT blocks. */
    static Set<Integer> placed(HomeView home, List<Integer> starts, boolean cart) {
        var shown = new LinkedHashSet<Integer>();
        for (String type : List.of("CROSS_SELL", "FBT")) {
            var blocks = home.zones().stream().flatMap(zone -> zone.placements().stream())
                    .filter(block -> type.equals(block.type())).toList();
            boolean fbt = "FBT".equals(type);
            boolean singles = fbt && blocks.size() > 1 && blocks.stream().allMatch(b -> b.products().size() == 1)
                    && blocks.stream().anyMatch(b -> starts.contains(b.products().get(0).productId()));
            blocks.stream().filter(block -> {
                if (!fbt && block.anchorProductId() != null) return starts.contains(block.anchorProductId());
                return singles || block.products().stream().anyMatch(p -> starts.contains(p.productId()));
            }).flatMap(block -> block.products().stream()).filter(p -> !cart || p.availability() == Availability.AVAILABLE)
                    .map(ProductCard::productId).filter(id -> !starts.contains(id) && (!cart || !shown.contains(id)))
                    .distinct().limit(cart && fbt ? 1 : 8).forEach(shown::add);
        }
        return shown;
    }
}
