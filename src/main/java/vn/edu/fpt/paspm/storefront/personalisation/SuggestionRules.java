package vn.edu.fpt.paspm.storefront.personalisation;

import java.math.BigDecimal;
import java.util.*;
import static java.util.Comparator.*;

/** Request-local ranking. All items in the map are public in this Store, including out-of-stock starts. */
public final class SuggestionRules {
    private SuggestionRules() {}
    public record Item(int id, String name, Integer category, String categoryName, boolean sellable,
                       BigDecimal weight, int baskets) {}
    public record Purchase(int id, int times) {}
    public record Group(List<Integer> ids, int anchor, String label, int baskets, int rank) {
        boolean from(int id) { return anchor == 0 ? ids.contains(id) : anchor == id; }
        boolean evidence() { return baskets >= 5 && ("HYBRID".equals(label) || "BEHAVIOR".equals(label)); }
    }
    public enum ReasonType { BOUGHT_TOGETHER, STORE_PICK, SAME_CATEGORY, BOUGHT_BEFORE }
    /** Why a product is suggested. The client writes its own sentence from these facts; {@link #text} is the English one. */
    public record Reason(ReasonType type, String name, String category, Integer count) {
        String text() {
            return switch (type) {
                case BOUGHT_TOGETHER -> "Bought together with " + name + another();
                case STORE_PICK -> "Picked by the store to go with " + name + another();
                case SAME_CATEGORY -> "Also in " + name;
                case BOUGHT_BEFORE -> "Bought " + count + (count == 1 ? " time" : " times");
            };
        }
        private String another() { return category == null ? "" : ", another " + category + " product"; }
    }
    public record Pick(int id, int level, Reason why) {
        public String reason() { return why.text(); }
    }
    public record Result(List<Pick> forYou, List<Pick> buyAgain) {}

    private enum Kind { CART, VIEWED, BOUGHT }
    private record Start(Item item, Kind kind, int order) {}
    private record Option(Start start, Group group, Item reference, Item target, int interest) {
        Pick pick(int level) {
            return new Pick(target.id(), level, new Reason(
                    group.evidence() ? ReasonType.BOUGHT_TOGETHER : ReasonType.STORE_PICK,
                    reference.name(), level == 2 ? reference.categoryName() : null, null));
        }
    }

    private static final Comparator<Option> DIRECT = comparing((Option o) -> o.start.kind)
            .thenComparing(comparingInt(Option::interest).reversed())
            .thenComparing(o -> !o.group.evidence())
            .thenComparing(o -> o.target.weight, reverseOrder())
            .thenComparingInt(o -> o.start.order).thenComparingInt(o -> o.group.rank)
            .thenComparingInt(o -> o.target.id);
    private static final Comparator<Option> RELATED = comparing((Option o) -> o.start.kind)
            .thenComparing(o -> o.group.baskets, reverseOrder())
            .thenComparing(o -> o.target.weight, reverseOrder())
            .thenComparingInt(o -> o.start.order).thenComparingInt(o -> o.group.rank)
            .thenComparingInt(o -> o.target.id).thenComparingInt(o -> o.reference.id);
    private static final Comparator<Item> CATEGORY = comparing(Item::weight, reverseOrder())
            .thenComparing(Item::baskets, reverseOrder()).thenComparingInt(Item::id);

    /** All three input lists are newest first. Keep full exclusion sets even after selecting ten starts. */
    public static Result suggest(Map<Integer,Item> items, List<Group> groups, List<Integer> cart,
                                 List<Integer> viewed, List<Purchase> purchases, boolean allowRelated) {
        var starts = new LinkedHashMap<Integer,Start>();
        var bought = new HashSet<Integer>();
        var excluded = new HashSet<>(cart);
        excluded.addAll(viewed);
        for (var purchase : purchases) bought.add(purchase.id);
        for (Kind kind : Kind.values()) {
            var ids = switch (kind) {
                case CART -> cart;
                case VIEWED -> viewed;
                case BOUGHT -> purchases.stream().map(Purchase::id).toList();
            };
            for (int id : ids) {
                if (starts.size() == 10) break;
                if (items.containsKey(id)) starts.putIfAbsent(id, new Start(items.get(id), kind, starts.size()));
            }
        }
        var byCategory = new HashMap<Integer,List<Item>>();
        for (var item : items.values()) {
            if (item.category != null) byCategory.computeIfAbsent(item.category, k -> new ArrayList<>()).add(item);
        }
        var targets = new HashMap<Integer,Item>();
        for (var item : items.values()) if (item.sellable && !excluded.contains(item.id)) targets.put(item.id, item);
        var direct = directOptions(starts, groups, targets, bought);
        var hasDirect = new HashSet<Start>();
        var chosen = new LinkedHashMap<Integer,Pick>();
        var perStart = new HashMap<Start,Integer>();
        var seen = new HashSet<Integer>();
        direct.sort(DIRECT);
        for (var option : direct) {
            if (chosen.size() == 8) break;
            if (seen.add(option.target.id) && perStart.merge(option.start, 1, Integer::sum) <= 3)
                chosen.put(option.target.id, option.pick(1));
        }
        for (var option : direct) if (chosen.containsKey(option.target.id)) hasDirect.add(option.start);
        if (chosen.size() < 4) {
            var related = new ArrayList<Option>();
            var categories = new HashSet<Integer>();
            for (var start : starts.values()) {
                var category = start.item.category;
                if (category == null || byCategory.get(category).size() * 2 > items.size()) continue;
                categories.add(category);
                if (!allowRelated || hasDirect.contains(start)) continue;
                borrow(related, start, groups, items, targets, bought);
            }
            int limit = Math.min(4, chosen.size() + 2);
            related.sort(RELATED);
            for (var option : related) {
                if (chosen.size() == limit) break;
                chosen.putIfAbsent(option.target.id, option.pick(2));
            }
            targets.values().stream().filter(i -> categories.contains(i.category) && !bought.contains(i.id))
                    .filter(i -> !chosen.containsKey(i.id)).sorted(CATEGORY).limit(4 - chosen.size())
                    .forEach(i -> chosen.put(i.id, new Pick(i.id, 3, new Reason(ReasonType.SAME_CATEGORY, i.categoryName, null, null))));
        }
        // Stable sorting preserves the newest purchase first for equal order counts.
        List<Pick> repeat = purchases.stream()
                .filter(p -> items.containsKey(p.id) && items.get(p.id).sellable && !cart.contains(p.id)
                        && !chosen.containsKey(p.id))
                .sorted(comparingInt(Purchase::times).reversed()).limit(8)
                .map(p -> new Pick(p.id, 0, new Reason(ReasonType.BOUGHT_BEFORE, null, null, p.times))).toList();
        return new Result(List.copyOf(chosen.values()), repeat);
    }

    /** Detail and cart never use purchase history, level 3 or interaction keys. */
    public static List<Integer> fallback(Map<Integer,Item> items, List<Group> unplaced, List<Group> groups,
                                         List<Integer> seeds, List<Integer> cart, boolean allowRelated) {
        var starts = new LinkedHashMap<Integer,Start>();
        for (int id : seeds) {
            if (items.containsKey(id)) starts.putIfAbsent(id, new Start(items.get(id), Kind.CART, starts.size()));
        }
        var targets = new HashMap<>(items);
        targets.keySet().removeAll(cart);
        targets.keySet().removeAll(seeds);
        targets.values().removeIf(item -> !item.sellable);
        var selected = new LinkedHashSet<Integer>();
        directOptions(starts, unplaced, targets, Set.of()).stream().sorted(DIRECT)
                .forEach(o -> selected.add(o.target.id));
        var counts = new HashMap<Integer,Integer>();
        for (Item item : items.values()) {
            if (item.category != null) counts.merge(item.category, 1, Integer::sum);
        }
        if (allowRelated && selected.size() < 8) {
            var options = new ArrayList<Option>();
            for (var start : starts.values()) {
                Integer category = start.item.category;
                if (category != null && counts.get(category) * 2 <= items.size()) {
                    borrow(options, start, groups, items, targets, Set.of());
                }
            }
            options.stream().sorted(RELATED).forEach(o -> selected.add(o.target.id));
        }
        return selected.stream().limit(8).toList();
    }

    private static List<Option> directOptions(Map<Integer,Start> starts, List<Group> groups,
                                              Map<Integer,Item> targets, Set<Integer> bought) {
        var direct = new ArrayList<Option>();
        for (var group : groups) {
            int interest = (int) group.ids.stream().filter(starts::containsKey).count();
            for (var start : starts.values()) {
                if (!group.from(start.item.id)) continue;
                collect(direct, start, start.item, group, interest, targets, bought);
            }
        }
        return direct;
    }

    private static void borrow(List<Option> related, Start start, List<Group> groups, Map<Integer,Item> items,
                               Map<Integer,Item> targets, Set<Integer> bought) {
        var category = start.item.category;
        for (var group : groups) {
            if (!group.evidence()) continue;
            for (int id : group.ids) {
                Item a = items.get(id);
                if (a != null && a.sellable && id != start.item.id && category.equals(a.category) && group.from(id))
                    collect(related, start, a, group, 0, targets, bought);
            }
        }
    }

    private static void collect(List<Option> out, Start start, Item reference, Group group, int interest,
                                   Map<Integer,Item> targets, Set<Integer> bought) {
        for (int id : group.ids) {
            if (id == reference.id || !targets.containsKey(id) || (start.kind == Kind.BOUGHT && bought.contains(id))) continue;
            out.add(new Option(start, group, reference, targets.get(id), interest));
        }
    }
}
